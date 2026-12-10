package io.harbordesk;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Batches {

  final Operations ops;
  final ObjectMapper json;
  final SheetGateway source;
  final StringRedisTemplate cache;
  final TransactionTemplate tx;

  Batches(
    Operations ops,
    ObjectMapper json,
    SheetGateway source,
    StringRedisTemplate cache,
    TransactionTemplate tx
  ) {
    this.ops = ops;
    this.json = json;
    this.source = source;
    this.cache = cache;
    this.tx = tx;
  }

  @Transactional
  public String submit(
    String id,
    List<SheetGateway.Entry> rows,
    String operator
  ) throws Exception {
    if (
      !Operations.valid(id, 100) ||
      rows == null ||
      rows.isEmpty() ||
      rows.size() > 300
    ) throw Operations.bad("批次需有编号和 1–300 行");
    var prior = ops
      .jdbc()
      .queryForList("select operator_name from import_batch where id=?", id);
    if (!prior.isEmpty()) {
      if (
        !operator.equals(prior.getFirst().get("operator_name"))
      ) throw Operations.bad("批次号冲突");
      var saved = ops
        .jdbc()
        .queryForList(
          "select shipment_id,payload from import_line where batch_id=?",
          id
        );
      if (saved.size() != rows.size()) throw Operations.bad(
        "批次号对应不同输入"
      );
      for (var r : rows) {
        String payload = json.writeValueAsString(r);
        if (
          saved.stream().noneMatch(s -> payload.equals(s.get("payload")))
        ) throw Operations.bad("批次号对应不同输入");
      }
      return id;
    }
    ops
      .jdbc()
      .update(
        "insert into import_batch(id,operator_name) values(?,?)",
        id,
        operator
      );
    var seen = new HashSet<String>();
    for (var r : rows) {
      if (
        r == null || !Operations.valid(r.id(), 100) || !seen.add(r.id())
      ) throw Operations.bad("运输编号缺失或重复");
      ops
        .jdbc()
        .update(
          "insert into import_line(batch_id,shipment_id,payload,result) values(?,?,?,'PENDING')",
          id,
          r.id(),
          json.writeValueAsString(r)
        );
    }
    return id;
  }

  @Scheduled(fixedDelayString = "${desk.lookup-ms:1000}")
  public void run() {
    var pending = ops.jdbc().queryForList(
      """
      select l.*,b.operator_name from import_line l join import_batch b on b.id=l.batch_id
      where result='PENDING' order by b.created_at,l.shipment_id limit 10
      """
    );
    for (var line : pending) {
      try {
        var r = json.readValue(
          (String) line.get("payload"),
          SheetGateway.Entry.class
        );
        var existing = ops
          .jdbc()
          .queryForList("select revision from shipment where id=?", r.id());
        var result = lookup(r);
        tx.executeWithoutResult(t -> {
          var row = new Operations.Row(
            r.id(),
            r.container(),
            r.customer(),
            r.recipient(),
            r.terminal(),
            result.eta(),
            result.state()
          );
          int inserted = ops.create(
            List.of(row),
            (String) line.get("operator_name")
          );
          if (inserted == 1 && r.owner() != null && !r.owner().isBlank()) {
            ops.one(
              "select id from auth.accounts where username=? and enabled=true",
              r.owner()
            );
            ops
              .jdbc()
              .update(
                "update shipment set owner_name=? where id=?",
                r.owner(),
                r.id()
              );
          }
          if (
            inserted == 0 && result.eta() != null && !existing.isEmpty()
          ) ops.updateEta(
            r.id(),
            result.eta(),
            (int) existing.getFirst().get("revision")
          );
          if (inserted == 0 && result.eta() == null && !existing.isEmpty()) ops
            .jdbc()
            .update(
              "update shipment set lookup_state=?,revision=revision+1 where id=? and revision=?",
              result.state(),
              r.id(),
              existing.getFirst().get("revision")
            );
          finish(line, result.state(), null);
        });
      } catch (Exception ex) {
        finish(line, "ERROR", "数据源或记录发生变化，请核对后重试");
      }
    }
  }

  @Scheduled(fixedDelay = 60000, initialDelay = 60000)
  public void syncStatus() {
    if (source.connected()) try {
      source.sync(ops, false);
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(getClass()).warn(
        "Sheet status sync pending: {}",
        e.getClass().getSimpleName()
      );
    }
  }

  private void finish(Map<String, Object> line, String state, String detail) {
    ops
      .jdbc()
      .update(
        "update import_line set result=?,detail=? where batch_id=? and shipment_id=?",
        state,
        detail,
        line.get("batch_id"),
        line.get("shipment_id")
      );
  }

  private SheetGateway.Lookup lookup(SheetGateway.Entry r) throws Exception {
    String key =
      "harbordesk:tracking:" +
      r.terminal() +
      ":" +
      r.id() +
      ":" +
      r.container();
    try {
      String hit = cache.opsForValue().get(key);
      if (hit != null) return json.readValue(hit, SheetGateway.Lookup.class);
    } catch (Exception ignored) {}
    var result = source.lookup(r);
    if (result.state().equals("FOUND")) try {
      cache
        .opsForValue()
        .set(key, json.writeValueAsString(result), Duration.ofMinutes(3));
    } catch (Exception ignored) {}
    return result;
  }
}
