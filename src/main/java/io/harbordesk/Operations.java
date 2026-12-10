package io.harbordesk;

import java.time.*;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Operations {

  record Row(
    String id,
    String container,
    String customer,
    String recipient,
    String terminal,
    LocalDate eta,
    String lookupState
  ) {}

  record NoticeQueued(String id) {}

  static String id() {
    return UUID.randomUUID().toString();
  }

  static ResponseStatusException bad(String text) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
  }

  private final JdbcTemplate db;

  JdbcTemplate jdbc() {
    return db;
  }

  private final ApplicationEventPublisher events;

  Operations(JdbcTemplate db, ApplicationEventPublisher events) {
    this.db = db;
    this.events = events;
  }

  Map<String, Object> one(String sql, Object... args) {
    return db
      .queryForList(sql, args)
      .stream()
      .findFirst()
      .orElseThrow(() ->
        new ResponseStatusException(HttpStatus.NOT_FOUND, "记录不存在")
      );
  }

  @Transactional
  public int create(List<Row> rows, String operator) {
    if (rows == null || rows.isEmpty() || rows.size() > 300) throw bad(
      "选择 1 至 300 行"
    );
    int inserted = 0;
    for (Row r : rows) {
      if (
        r == null ||
        !valid(r.id(), 100) ||
        !valid(r.customer(), 120) ||
        !valid(r.container(), 32) ||
        !valid(r.terminal(), 12) ||
        !valid(r.recipient(), 254) ||
        !r.recipient().matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+") ||
        !Set.of("FOUND", "NOT_FOUND", "NO_ETA", "UNAVAILABLE").contains(
          String.valueOf(r.lookupState())
        ) ||
        r.lookupState().equals("FOUND") != (r.eta() != null)
      ) throw bad("表格字段或查询结果无效");
      var existing = db.queryForList(
        "select container,customer,recipient,terminal from shipment where id=?",
        r.id()
      );
      if (!existing.isEmpty()) {
        if (
          !r.container().equals(existing.getFirst().get("container")) ||
          !r.customer().equals(existing.getFirst().get("customer")) ||
          !r.recipient().equals(existing.getFirst().get("recipient")) ||
          !r.terminal().equals(existing.getFirst().get("terminal"))
        ) throw bad("原单柜号、客户、邮箱或码头不匹配，请核对：" + r.id());
        continue;
      }
      inserted += db.update(
        "insert into shipment(id,container,customer,recipient,terminal,eta,lookup_state,owner_name,created_by) values(?,?,?,?,?,?,?,?,?)",
        r.id(),
        r.container(),
        r.customer(),
        r.recipient(),
        r.terminal(),
        r.eta(),
        r.lookupState(),
        operator,
        operator
      );
    }
    return inserted;
  }

  static boolean valid(String s, int max) {
    return s != null && !s.isBlank() && s.length() <= max;
  }

  @Transactional
  public String notifyCustomer(List<String> ids, LocalDate receiptDate) {
    if (
      ids == null || ids.isEmpty() || ids.size() > 100 || receiptDate == null
    ) throw bad("选择同一客户的货柜和收货日期");
    var ships = ids
      .stream()
      .distinct()
      .sorted()
      .map(id -> one("select * from shipment where id=? for update", id))
      .toList();
    String customer = (String) ships.getFirst().get("customer"),
      email = (String) ships.getFirst().get("recipient");
    String notice = id();
    StringBuilder body = new StringBuilder(
      "Please confirm receipt on " +
        receiptDate +
        " for each container below:\n"
    );
    for (var ship : ships) {
      if (
        !customer.equals(ship.get("customer")) ||
        !email.equals(ship.get("recipient"))
      ) throw bad("仅可合并同一客户和收件人");
      if (
        !"FOUND".equals(ship.get("lookup_state")) ||
        date(ship, "eta").isAfter(receiptDate)
      ) throw bad("ETA 缺失或晚于收货日期");
      if (
        ship.get("receipt_date") != null &&
        date(ship, "receipt_date").equals(receiptDate) &&
        ship.get("change_note") == null
      ) throw bad("此安排已有通知；变更安排后才能再次发送");
      body
        .append(ship.get("container"))
        .append(" | ")
        .append(ship.get("terminal"))
        .append(" | ETA ")
        .append(ship.get("eta"))
        .append('\n');
    }
    db.update(
      "insert into notice(id,customer,recipient,body,delivery) values(?,?,?,?,'QUEUED')",
      notice,
      customer,
      email,
      body.toString()
    );
    for (var ship : ships) {
      String sid = (String) ship.get("id");
      int rev = (int) ship.get("revision") + 1;
      supersede(sid);
      db.update(
        "update shipment set revision=?,receipt_date=?,change_note=null where id=?",
        rev,
        receiptDate,
        sid
      );
      db.update(
        "insert into confirmation(id,notice_id,shipment_id,revision,terminal,eta,receipt_date,state) values(?,?,?,?,?,?,?,'PENDING')",
        id(),
        notice,
        sid,
        rev,
        ship.get("terminal"),
        ship.get("eta"),
        receiptDate
      );
    }
    events.publishEvent(new NoticeQueued(notice));
    return notice;
  }

  private void supersede(String shipment) {
    db.update(
      "update confirmation set state='SUPERSEDED' where shipment_id=? and state<>'SUPERSEDED'",
      shipment
    );
    db.update(
      "update task set is_open=false where confirmation_id in (select id from confirmation where shipment_id=?)",
      shipment
    );
  }

  static LocalDate date(Map<String, Object> r, String key) {
    return LocalDate.parse(r.get(key).toString());
  }

  @Transactional
  public void updateEta(String shipment, LocalDate eta, int expectedVersion) {
    if (eta == null) throw bad("ETA 必填");
    var ship = one("select * from shipment where id=? for update", shipment);
    if (
      (int) ship.get("revision") != expectedVersion
    ) throw new ResponseStatusException(
      HttpStatus.CONFLICT,
      "记录已变化，请刷新"
    );
    if (
      eta.toString().equals(String.valueOf(ship.get("eta"))) &&
      "FOUND".equals(ship.get("lookup_state"))
    ) return;
    boolean conflict =
      ship.get("receipt_date") != null &&
      eta.isAfter(date(ship, "receipt_date"));
    String note = conflict
      ? "ETA " + eta + " 晚于原收货日 " + ship.get("receipt_date")
      : (String) ship.get("change_note");
    if (conflict) supersede(shipment);
    db.update(
      "update shipment set eta=?,lookup_state='FOUND',revision=revision+1,change_note=? where id=?",
      eta,
      note,
      shipment
    );
  }

  List<Map<String, Object>> list(String q, int page, int size) {
    if (
      page < 0 || page > 100000 || size < 1 || size > 100 || q.length() > 120
    ) throw bad("分页或搜索参数越界");
    String like = "%" + q.toLowerCase(Locale.ROOT) + "%";
    return db.queryForList(
      """
      select s.*, c.state as confirmation_state,c.id as item_id from shipment s left join confirmation c
      on c.shipment_id=s.id and c.state<>'SUPERSEDED'
      where lower(s.container) like ? or lower(s.customer) like ? or lower(s.owner_name) like ?
      order by s.created_at desc,s.id limit ? offset ?
      """,
      like,
      like,
      like,
      size,
      page * size
    );
  }

  void task(String item, String kind, String note) {
    // Callers hold the confirmation row lock.
    if (
      db.queryForObject(
        "select count(*) from task where confirmation_id=? and kind=?",
        Integer.class,
        item,
        kind
      ) == 0
    ) db.update(
      """
      insert into task(id,confirmation_id,kind,owner_name,note,is_open)
      select ?,c.id,?,s.owner_name,?,true from confirmation c join shipment s on s.id=c.shipment_id where c.id=?
      """,
      id(),
      kind,
      note,
      item
    );
  }

  @Transactional
  public void confirm(String item, String evidence) {
    var c = one("select * from confirmation where id=? for update", item);
    if ("SUPERSEDED".equals(c.get("state"))) throw bad("旧安排已失效");
    if (!valid(evidence, 5000)) throw bad("请填写确认依据");
    if ("CONFIRMED".equals(c.get("state"))) return;
    if (
      !"SENT".equals(
        one("select delivery from notice where id=?", c.get("notice_id")).get(
          "delivery"
        )
      )
    ) throw bad("通知尚未发出");
    db.update(
      "update confirmation set state='CONFIRMED',evidence=? where id=?",
      evidence,
      item
    );
    db.update("update task set is_open=false where confirmation_id=?", item);
  }
}
