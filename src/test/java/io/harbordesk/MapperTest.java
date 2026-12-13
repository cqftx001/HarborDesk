package io.harbordesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.harbordesk.common.util.Ids;
import io.harbordesk.importing.ImportBatchMapper;
import io.harbordesk.importing.ImportBatchMapper.SavedLine;
import io.harbordesk.notice.ConfirmationMapper;
import io.harbordesk.notice.ConfirmationState;
import io.harbordesk.notice.DeliveryStatus;
import io.harbordesk.notice.NoticeMapper;
import io.harbordesk.reply.ReplyDecision;
import io.harbordesk.reply.ReplyMapper;
import io.harbordesk.reply.SuggestionMapper;
import io.harbordesk.shipment.HistoryPage;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.shipment.ShipmentService;
import io.harbordesk.shipment.ShipmentSummary;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskMapper;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checks every mapper statement and its column mapping against a real schema. Runs on H2 by
 * default; pass -Dmapper.db=jdbc:postgresql://... -Dmapper.user=.. -Dmapper.password=.. for PostgreSQL.
 */
@SpringBootTest(
  properties = {
    "spring.datasource.url=${mapper.db:jdbc:h2:mem:mapper;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${mapper.user:sa}",
    "spring.datasource.password=${mapper.password:}",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class MapperTest {

  @Autowired ShipmentMapper shipments;
  @Autowired NoticeMapper notices;
  @Autowired ConfirmationMapper confirmations;
  @Autowired ReplyMapper replies;
  @Autowired SuggestionMapper suggestions;
  @Autowired TaskMapper tasks;
  @Autowired ImportBatchMapper batches;
  @Autowired TransactionTemplate tx;
  @Autowired ShipmentService service;
  @Autowired JdbcTemplate db;

  final LocalDate eta = LocalDate.of(2027, 1, 5);
  String owner, ship, notice, item;

  /** One shipment asked about in one queued notice, with names unique to this test. */
  @BeforeEach
  void seed() {
    owner = "op-" + Ids.newId().substring(0, 8);
    ship = Ids.newId();
    notice = Ids.newId();
    String container = "HDKU" + ship.substring(0, 7).toUpperCase();
    assertThat(
      shipments.insert(
        new NewShipment(ship, container, "Acme", "ops@example.invalid", "W182", eta, LookupState.FOUND),
        owner
      )
    ).isEqualTo(1);
    shipments.savePlan(ship, 1, eta.plusDays(2));
    notices.insertQueued(notice, "Acme", "ops@example.invalid", "body");
    confirmations.insertPending(notice, ship, 1, "W182", eta, eta.plusDays(2));
    item = confirmations.findItems(notice).getFirst().confirmationId();
  }

  @Test
  void shipmentColumnsMapAndNullsStayNull() {
    var s = shipments.findById(ship).orElseThrow();
    assertThat(s.lookupState()).isEqualTo(LookupState.FOUND);
    assertThat(s.eta()).isEqualTo(eta);
    assertThat(s.receiptDate()).isEqualTo(eta.plusDays(2));
    assertThat(s.revision()).isEqualTo(1);
    assertThat(s.ownerName()).isEqualTo(owner);
    assertThat(s.createdBy()).isEqualTo(owner);
    assertThat(s.createdAt()).isNotNull();
    assertThat(s.changeNote()).isNull();

    String noEta = Ids.newId();
    shipments.insert(
      new NewShipment(noEta, "C1", "Acme", "a@example.invalid", "W182", null, LookupState.NO_ETA), owner);
    assertThat(shipments.findById(noEta).orElseThrow().eta()).isNull();
    assertThat(shipments.findById("missing")).isEmpty();
  }

  @Test
  void shipmentUpdates() {
    shipments.updateEta(ship, eta.plusDays(9), "late");
    var s = shipments.findByIdForUpdate(ship).orElseThrow();
    assertThat(s.eta()).isEqualTo(eta.plusDays(9));
    assertThat(s.changeNote()).isEqualTo("late");
    assertThat(s.revision()).isEqualTo(2);

    shipments.updateLookupState(ship, LookupState.NOT_FOUND, 1); // stale revision: no change
    assertThat(shipments.findById(ship).orElseThrow().lookupState()).isEqualTo(LookupState.FOUND);
    shipments.updateLookupState(ship, LookupState.NOT_FOUND, 2);
    assertThat(shipments.findById(ship).orElseThrow().lookupState()).isEqualTo(LookupState.NOT_FOUND);

    shipments.requestNewNotice(notice);
    assertThat(shipments.findById(ship).orElseThrow().changeNote()).isEqualTo("请重新生成通知");
  }

  @Test
  void unfinishedFollowsTheWorkStillToDo() {
    String fresh = insertShipment("Acme"); // imported, never planned
    assertThat(unfinished()).contains(ship, fresh);
    assertThat(shipments.findSummaries(List.of(ship))).extracting("id").contains(ship);

    confirmations.markConfirmed(item, "ok");
    assertThat(unfinished()).contains(fresh).doesNotContain(ship);

    shipments.updateEta(ship, eta.plusDays(9), "late"); // plan lost: needs a new one
    confirmations.supersedeForShipment(ship);
    var row = shipments.findUnfinished(1000).stream().filter(s -> s.id().equals(ship)).findFirst().orElseThrow();
    assertThat(row.confirmationState()).isNull();
    assertThat(row.changeNote()).isEqualTo("late");
  }

  @Test
  void historyFiltersAreOptionalAndBound() {
    String container = shipments.findById(ship).orElseThrow().container();
    var found = history(container, null, null).getFirst();
    assertThat(found.id()).isEqualTo(ship);
    assertThat(found.confirmationId()).isEqualTo(item);
    assertThat(found.confirmationState()).isEqualTo(ConfirmationState.PENDING);
    assertThat(found.createdAt()).isNotNull();
    assertThat(history(container, "someone else", null)).isEmpty();
    assertThat(history("' or 1=1 --", null, null)).isEmpty();
    assertThat(history(null, null, null)).isNotEmpty();

    var now = OffsetDateTime.now(ZoneOffset.UTC);
    assertThat(shipments.findHistory(container, null, now.minusDays(1), now.plusDays(1), null, 5)).hasSize(1);
    assertThat(shipments.findHistory(container, null, now.plusDays(1), null, null, 5)).isEmpty();
    assertThat(shipments.findHistory(container, null, null, now.minusDays(1), null, 5)).isEmpty();
  }

  /** 45 rows in three groups sharing one timestamp each, so page borders fall inside a group. */
  @Test
  void pagesNeitherRepeatNorSkipRows() {
    String customer = "Paging " + owner;
    var expected = new HashSet<String>();
    for (int i = 0; i < 45; i++) {
      String id = insertShipment(customer);
      db.update("update shipment set created_at=? where id=?",
        OffsetDateTime.parse("2026-03-0" + (1 + i / 15) + "T00:00:00.123456Z"), id);
      expected.add(id);
    }
    var seen = new ArrayList<String>();
    String cursor = null;
    int pages = 0;
    do {
      HistoryPage page = service.history(null, customer, null, null, cursor);
      page.items().forEach(s -> seen.add(s.id()));
      cursor = page.next();
      pages++;
      insertShipment(customer); // newer rows arriving while paging do not shift later pages
    } while (cursor != null);
    assertThat(pages).isEqualTo(3);
    assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
    assertThatThrownBy(() -> service.history(null, null, null, null, "not-a-cursor"))
      .hasMessageContaining("翻页位置无效");
  }

  @Test
  void historyDatesFollowTheChinaCalendar() {
    String customer = "Zone " + owner;
    String id = insertShipment(customer);
    // 00:30 on 2 March in Shanghai is still 1 March in UTC.
    db.update("update shipment set created_at=? where id=?", OffsetDateTime.parse("2026-03-01T16:30:00Z"), id);
    LocalDate first = LocalDate.of(2026, 3, 1), second = first.plusDays(1);
    assertThat(service.history(null, customer, second, second, null).items()).hasSize(1);
    assertThat(service.history(null, customer, first, first, null).items()).isEmpty();
  }

  @Test
  void handoffMovesOwnerAndOpenTasks() {
    tasks.createIfAbsent(item, TaskKind.OVERDUE, "note");
    String next = owner + "-b";
    shipments.updateOwner(ship, next);
    tasks.reassignOpenTasks(ship, next);
    shipments.insertHandoff(ship, owner, next, "shift change");
    assertThat(tasks.findOpenByOwner(owner)).isEmpty();
    assertThat(tasks.findOpenByOwner(next)).hasSize(1);
    var h = shipments.findHandoffs(ship).getFirst();
    assertThat(h.ownerName()).isEqualTo(next);
    assertThat(h.createdAt()).isNotNull();
  }

  @Test
  void noticeLifecycle() {
    assertThat(notices.findById(notice).orElseThrow().delivery()).isEqualTo(DeliveryStatus.QUEUED);
    assertThat(notices.findQueuedIds(1000)).contains(notice);
    notices.markSending(notice);
    assertThat(notices.findByIdForUpdate(notice).orElseThrow().sendingSince()).isNotNull();

    var now = OffsetDateTime.now(ZoneOffset.UTC);
    notices.moveStuckSendingToVerify(now.plusMinutes(1));
    assertThat(notices.findById(notice).orElseThrow().delivery()).isEqualTo(DeliveryStatus.VERIFY);

    notices.markSent(notice, now.minusDays(2), now.minusDays(1));
    assertThat(notices.findDueWithoutFollowup(1000)).contains(notice);
    assertThat(confirmations.findIdsPastDue(notice)).containsExactly(item);
    tasks.createIfAbsent(item, TaskKind.OVERDUE, "note");
    assertThat(notices.findDueWithoutFollowup(1000)).doesNotContain(notice);

    var backlog = tasks.backlogByOwner().stream().filter(b -> b.ownerName().equals(owner)).findFirst().orElseThrow();
    assertThat(backlog.pending()).isEqualTo(1);
    assertThat(backlog.overdue()).isEqualTo(1);
    notices.updateDelivery(notice, DeliveryStatus.CANCELLED);
    assertThat(notices.findRecent()).isNotEmpty();
  }

  @Test
  void confirmationReadsFillDeliveryOnlyInHistory() {
    var locked = confirmations.findByIdForUpdate(item).orElseThrow();
    assertThat(locked.state()).isEqualTo(ConfirmationState.PENDING);
    assertThat(locked.delivery()).isNull();
    assertThat(locked.sentAt()).isNull();

    confirmations.markConfirmed(item, "ok");
    var past = confirmations.findHistory(ship).getFirst();
    assertThat(past.state()).isEqualTo(ConfirmationState.CONFIRMED);
    assertThat(past.evidence()).isEqualTo("ok");
    assertThat(past.delivery()).isEqualTo(DeliveryStatus.QUEUED);

    assertThat(confirmations.countSuperseded(notice)).isZero();
    confirmations.supersedeForNotice(notice);
    assertThat(confirmations.countSuperseded(notice)).isEqualTo(1);
  }

  @Test
  void tasksAreCreatedOnceAndClosed() {
    tasks.createIfAbsent(item, TaskKind.OVERDUE, "first");
    tasks.createIfAbsent(item, TaskKind.OVERDUE, "second");
    tasks.createIfAbsent(item, TaskKind.REVIEW, "review");
    assertThat(tasks.findOpenByOwner(owner)).extracting("note").containsExactly("first", "review");
    // The unique constraint still guards callers that skip the check, as a Spring exception.
    assertThatThrownBy(() -> tasks.insert(Ids.newId(), item, TaskKind.OVERDUE, "dup"))
      .isInstanceOf(DuplicateKeyException.class);
    tasks.closeKind(item, TaskKind.REVIEW);
    assertThat(tasks.findOpenByOwner(owner)).hasSize(1);
    tasks.closeForConfirmation(item);
    tasks.closeForShipment(ship);
    assertThat(tasks.findOpenByOwner(owner)).isEmpty();
  }

  @Test
  void repliesAndSuggestions() {
    String message = "<" + Ids.newId() + "@x>";
    replies.insert(message, notice, "text", "[]");
    assertThat(replies.findByMessageId(message).orElseThrow().decisionJson()).isEqualTo("[]");
    assertThat(replies.findByShipment(ship).getFirst().messageId()).isEqualTo(message);

    // A missing quote is stored as an empty string.
    suggestions.insertOpen(item, message, new ReplyDecision(item, "REVIEW", null, eta.plusDays(4), "busy"));
    var row = suggestions.findOpen(owner).getFirst();
    assertThat(row.proposedDate()).isEqualTo(eta.plusDays(4));
    assertThat(row.quote()).isEmpty();
    assertThat(row.receiptDate()).isEqualTo(eta.plusDays(2));
    assertThat(suggestions.findByReply(item, message)).contains(row);
    assertThat(suggestions.findOpenForUpdate(row.id())).contains(row);
    assertThat(suggestions.countOpen(item)).isEqualTo(1);
    suggestions.close(row.id(), "DISMISSED");
    assertThat(suggestions.findOpenForUpdate(row.id())).isEmpty();
    assertThat(suggestions.countOpen(item)).isZero();
  }

  @Test
  void importLinesGoInAsOneBatch() {
    String batch = Ids.newId();
    batches.insertBatch(batch, owner);
    batches.insertPendingLines(
      batch, IntStream.range(0, 300).mapToObj(i -> new SavedLine("S" + i, "{\"n\":" + i + "}")).toList());
    assertThat(batches.findOperator(batch)).contains(owner);
    assertThat(batches.findLines(batch)).hasSize(300).contains(new SavedLine("S7", "{\"n\":7}"));
    assertThat(batches.findPending(10000)).anyMatch(l -> l.batchId().equals(batch) && l.operator().equals(owner));
    batches.finishLine(batch, "S0", "FOUND", null);
    var first = batches.findProgress(batch).getFirst();
    assertThat(first.result()).isEqualTo("FOUND");
    assertThat(first.detail()).isNull();
  }

  /**
   * MyBatis' default first-level cache would return the first result again here. Re-reading after
   * another transaction committed must show the new row (READ COMMITTED).
   */
  @Test
  void repeatedReadInOneTransactionSeesOtherCommits() {
    var other = new TransactionTemplate(tx.getTransactionManager());
    other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    tx.executeWithoutResult(status -> {
      assertThat(shipments.findById(ship).orElseThrow().ownerName()).isEqualTo(owner);
      other.executeWithoutResult(s -> shipments.updateOwner(ship, "someone-else"));
      assertThat(shipments.findById(ship).orElseThrow().ownerName()).isEqualTo("someone-else");
    });
  }

  private List<String> unfinished() {
    return shipments.findUnfinished(1000).stream().map(ShipmentSummary::id).toList();
  }

  private List<ShipmentSummary> history(String container, String customer, OffsetDateTime from) {
    return shipments.findHistory(container, customer, from, null, null, 20);
  }

  private String insertShipment(String customer) {
    String id = Ids.newId();
    shipments.insert(
      new NewShipment(id, "X" + id.substring(0, 8), customer, "a@example.invalid", "W182", eta, LookupState.FOUND),
      owner);
    return id;
  }
}
