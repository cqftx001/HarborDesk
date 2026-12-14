package io.harbordesk;

import static org.junit.jupiter.api.Assertions.*;

import io.harbordesk.common.util.Ids;
import io.harbordesk.importing.ImportBatchService;
import io.harbordesk.importing.SheetRow;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.reply.IncomingReply;
import io.harbordesk.reply.ReplyService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentService;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/** End-to-end business rules against an in-memory database, offline reply rules, no MQ/SMTP. */
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:desk-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.followup=PT0S",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class ConfirmationFlowTest {

  @Autowired
  ShipmentService shipments;

  @Autowired
  NoticeService notices;

  @Autowired
  NoticeDispatcher dispatcher;

  @Autowired
  ReplyService replies;

  @Autowired
  ImportBatchService imports;

  @Autowired
  JdbcTemplate db;

  final LocalDate eta = LocalDate.of(2027, 1, 5);
  final LocalDate receipt = eta.plusDays(2);
  final String email = "ops@example.invalid";

  private String newShipment() {
    String id = Ids.newId();
    shipments.create(
      List.of(
        new NewShipment(id, "C" + id.substring(0, 8), "Acme", email, "W182", eta, LookupState.FOUND)
      ),
      "operator"
    );
    return id;
  }

  private String confirmationId(String notice, String shipment) {
    return db.queryForObject(
      "select id from confirmation where shipment_id=? and notice_id=?",
      String.class,
      shipment,
      notice
    );
  }

  private String container(String shipment) {
    return db.queryForObject("select container from shipment where id=?", String.class, shipment);
  }

  private String state(String confirmationId) {
    return db.queryForObject(
      "select state from confirmation where id=?",
      String.class,
      confirmationId
    );
  }

  private IncomingReply reply(String text) {
    return new IncomingReply(Ids.newId(), email, text);
  }

  @Test
  void partialReplyCreatesOnlyOneFollowupAndReplayIsHarmless() {
    var a = newShipment();
    var b = newShipment();
    var c = newShipment();
    String n = notices.createNotice(List.of(a, b, c), receipt);
    dispatcher.deliver(n);
    var r = reply(
      container(a) + ": 确认 " + receipt + "\n" +
      container(b) + ": 确认 " + receipt + "\n" +
      container(c) + ": 待确认"
    );
    assertEquals(replies.apply(n, r), replies.apply(n, r));
    dispatcher.markOverdue(n);
    dispatcher.markOverdue(n);
    assertEquals("CONFIRMED", state(confirmationId(n, a)));
    assertEquals("CONFIRMED", state(confirmationId(n, b)));
    assertEquals("PENDING", state(confirmationId(n, c)));
    assertEquals(
      1,
      db.queryForObject(
        "select count(*) from task where confirmation_id=? and kind='OVERDUE' and is_open",
        Integer.class,
        confirmationId(n, c)
      )
    );
  }

  @Test
  void etaConflictAndLateOldReplyLeaveNewPlanPending() {
    var s = newShipment();
    var first = notices.createNotice(List.of(s), receipt);
    dispatcher.deliver(first);
    shipments.updateEta(s, receipt.plusDays(1), 1);
    assertThrows(ResponseStatusException.class, () ->
      shipments.updateEta(s, receipt.plusDays(2), 1)
    );
    var second = notices.createNotice(List.of(s), receipt.plusDays(3));
    dispatcher.deliver(second);
    replies.apply(first, reply(container(s) + ": 确认 " + receipt));
    assertEquals("SUPERSEDED", state(confirmationId(first, s)));
    assertEquals("PENDING", state(confirmationId(second, s)));
  }

  @Test
  void minorEtaChangePreservesExistingConfirmation() {
    var s = newShipment();
    var n = notices.createNotice(List.of(s), receipt);
    dispatcher.deliver(n);
    notices.confirm(confirmationId(n, s), "电话核对");
    shipments.updateEta(s, eta.plusDays(1), 1);
    assertEquals("CONFIRMED", state(confirmationId(n, s)));
  }

  @Test
  void ambiguousAndWrongSenderCannotConfirm() {
    var s = newShipment();
    var n = notices.createNotice(List.of(s), receipt);
    dispatcher.deliver(n);
    assertThrows(ResponseStatusException.class, () ->
      replies.apply(n, new IncomingReply(Ids.newId(), "other@example.invalid", "OK"))
    );
    replies.apply(n, reply("收到，再问一下仓库"));
    assertEquals("PENDING", state(confirmationId(n, s)));
    assertEquals(
      "REVIEW",
      db.queryForObject(
        "select kind from task where confirmation_id=?",
        String.class,
        confirmationId(n, s)
      )
    );
  }

  @Test
  void concurrentDeadlineAndConfirmationConverge() throws Exception {
    var s = newShipment();
    var n = notices.createNotice(List.of(s), receipt);
    dispatcher.deliver(n);
    var item = confirmationId(n, s);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var start = new CountDownLatch(1);
      var deadline = pool.submit(() -> {
        start.await();
        dispatcher.markOverdue(n);
        return true;
      });
      var confirm = pool.submit(() -> {
        start.await();
        notices.confirm(item, "客户电话确认");
        return true;
      });
      start.countDown();
      deadline.get(10, TimeUnit.SECONDS);
      confirm.get(10, TimeUnit.SECONDS);
    }
    assertEquals("CONFIRMED", state(item));
    assertEquals(
      0,
      db.queryForObject(
        "select count(*) from task where confirmation_id=? and is_open",
        Integer.class,
        item
      )
    );
  }

  @Test
  void batchKeyCannotBeReusedWithDifferentInput() throws Exception {
    String id = Ids.newId();
    var row = new SheetRow(newShipment(), "ABCD", "Acme", email, "W182", eta);
    assertEquals(id, imports.submit(id, List.of(row), "operator"));
    assertEquals(id, imports.submit(id, List.of(row), "operator"));
    assertThrows(ResponseStatusException.class, () ->
      imports.submit(
        id,
        List.of(new SheetRow("other", "A", "B", email, "W182", eta)),
        "operator"
      )
    );
  }

  /** The ETA moved while the email was still queued: the customer must not get the old date. */
  @Test
  void aQueuedNoticeWithAnOldEtaIsNotSent() {
    var a = newShipment();
    var b = newShipment();
    String n = notices.createNotice(List.of(a, b), receipt);
    shipments.updateEta(a, eta.plusDays(1), 1); // still before the receipt date, so no conflict
    dispatcher.deliver(n);
    assertEquals(
      "CANCELLED",
      db.queryForObject("select delivery from notice where id=?", String.class, n)
    );
    String again = notices.createNotice(List.of(a, b), receipt);
    dispatcher.deliver(again);
    String body = db.queryForObject("select body from notice where id=?", String.class, again);
    assertTrue(body.contains(container(a) + " | W182 | ETA " + eta.plusDays(1)), body);
    assertEquals("PENDING", state(confirmationId(again, b)));
  }

  /** The offline rules read a mixed reply too, so the demo needs no model. */
  @Test
  void offlineRulesReadAMixedReply() {
    var a = newShipment();
    var b = newShipment();
    var c = newShipment();
    String n = notices.createNotice(List.of(a, b, c), receipt);
    dispatcher.deliver(n);
    var result = replies.apply(
      n,
      reply(container(a) + ": 确认 " + receipt + "\n" + container(b) + ": 改到 " + receipt.plusDays(3))
    );
    assertEquals("CONFIRMED", state(confirmationId(n, a)));
    assertEquals(
      receipt.plusDays(3),
      result.stream().filter(d -> d.confirmationId().equals(confirmationId(n, b)))
        .findFirst().orElseThrow().proposedDate()
    );
    assertEquals("PENDING", state(confirmationId(n, c)));
    assertEquals(
      0,
      db.queryForObject(
        "select count(*) from task where confirmation_id=?", Integer.class, confirmationId(n, c))
    );
  }
}
