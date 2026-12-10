package io.harbordesk;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:desk-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.followup=PT0S",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class OperationsTest {

  @Autowired
  Operations ops;

  @Autowired
  Dispatch dispatch;

  @Autowired
  Replies replies;

  @Autowired
  Batches batches;

  final LocalDate eta = LocalDate.of(2027, 1, 5),
    date = eta.plusDays(2);
  final String email = "ops@example.invalid";

  private String ship() {
    String id = Operations.id();
    ops.create(
      List.of(
        new Operations.Row(
          id,
          "C" + id.substring(0, 8),
          "Acme",
          email,
          "W182",
          eta,
          "FOUND"
        )
      ),
      "operator"
    );
    return id;
  }

  private String item(String notice, String ship) {
    return (String) ops
      .one(
        "select id from confirmation where shipment_id=? and notice_id=?",
        ship,
        notice
      )
      .get("id");
  }

  private String container(String id) {
    return (String) ops
      .one("select container from shipment where id=?", id)
      .get("container");
  }

  private String state(String id) {
    return (String) ops
      .one("select state from confirmation where id=?", id)
      .get("state");
  }

  @Test
  void partialReplyCreatesOnlyOneFollowupAndReplayIsHarmless() {
    var a = ship();
    var b = ship();
    var c = ship();
    String n = ops.notifyCustomer(List.of(a, b, c), date);
    dispatch.deliver(n);
    var r = new Replies.Incoming(
      Operations.id(),
      email,
      container(a) +
        ": 确认 " +
        date +
        "\n" +
        container(b) +
        ": 确认 " +
        date +
        "\n" +
        container(c) +
        ": 待确认"
    );
    assertEquals(replies.apply(n, r), replies.apply(n, r));
    dispatch.due(n);
    dispatch.due(n);
    assertEquals("CONFIRMED", state(item(n, a)));
    assertEquals("CONFIRMED", state(item(n, b)));
    assertEquals("PENDING", state(item(n, c)));
    assertEquals(
      1,
      ops
        .jdbc()
        .queryForObject(
          "select count(*) from task where confirmation_id=? and kind='OVERDUE' and is_open",
          Integer.class,
          item(n, c)
        )
    );
  }

  @Test
  void etaConflictAndLateOldReplyLeaveNewPlanPending() {
    var s = ship();
    var first = ops.notifyCustomer(List.of(s), date);
    dispatch.deliver(first);
    ops.updateEta(s, date.plusDays(1), 1);
    assertThrows(ResponseStatusException.class, () ->
      ops.updateEta(s, date.plusDays(2), 1)
    );
    var second = ops.notifyCustomer(List.of(s), date.plusDays(3));
    dispatch.deliver(second);
    replies.apply(
      first,
      new Replies.Incoming(
        Operations.id(),
        email,
        container(s) + ": 确认 " + date
      )
    );
    assertEquals("SUPERSEDED", state(item(first, s)));
    assertEquals("PENDING", state(item(second, s)));
  }

  @Test
  void minorEtaChangePreservesExistingConfirmation() {
    var s = ship();
    var n = ops.notifyCustomer(List.of(s), date);
    dispatch.deliver(n);
    ops.confirm(item(n, s), "电话核对");
    ops.updateEta(s, eta.plusDays(1), 1);
    assertEquals("CONFIRMED", state(item(n, s)));
  }

  @Test
  void ambiguousAndWrongSenderCannotConfirm() {
    var s = ship();
    var n = ops.notifyCustomer(List.of(s), date);
    dispatch.deliver(n);
    assertThrows(ResponseStatusException.class, () ->
      replies.apply(
        n,
        new Replies.Incoming(Operations.id(), "other@example.invalid", "OK")
      )
    );
    replies.apply(
      n,
      new Replies.Incoming(Operations.id(), email, "收到，再问一下仓库")
    );
    assertEquals("PENDING", state(item(n, s)));
    assertEquals(
      "REVIEW",
      ops
        .one("select kind from task where confirmation_id=?", item(n, s))
        .get("kind")
    );
  }

  @Test
  void concurrentDeadlineAndConfirmationConverge() throws Exception {
    var s = ship();
    var n = ops.notifyCustomer(List.of(s), date);
    dispatch.deliver(n);
    var item = item(n, s);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var a = pool.submit(() -> {
        start.await();
        dispatch.due(n);
        return true;
      });
      var b = pool.submit(() -> {
        start.await();
        ops.confirm(item, "客户电话确认");
        return true;
      });
      start.countDown();
      a.get(10, TimeUnit.SECONDS);
      b.get(10, TimeUnit.SECONDS);
    }
    assertEquals("CONFIRMED", state(item));
    assertEquals(
      0,
      ops
        .jdbc()
        .queryForObject(
          "select count(*) from task where confirmation_id=? and is_open",
          Integer.class,
          item
        )
    );
  }

  @Test
  void batchKeyCannotBeReusedWithDifferentInput() throws Exception {
    String id = Operations.id();
    var entry = new SheetGateway.Entry(
      ship(),
      "ABCD",
      "Acme",
      email,
      "W182",
      eta
    );
    assertEquals(id, batches.submit(id, List.of(entry), "operator"));
    assertEquals(id, batches.submit(id, List.of(entry), "operator"));
    assertThrows(ResponseStatusException.class, () ->
      batches.submit(
        id,
        List.of(new SheetGateway.Entry("other", "A", "B", email, "W182", eta)),
        "operator"
      )
    );
  }
}
