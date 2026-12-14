package io.harbordesk;

import static io.harbordesk.notice.ConfirmationState.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.common.util.Ids;
import io.harbordesk.importing.ImportBatchService;
import io.harbordesk.importing.PortLookup;
import io.harbordesk.importing.SheetRow;
import io.harbordesk.importing.TrackingResult;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.reply.IncomingReply;
import io.harbordesk.reply.ReplyService;
import io.harbordesk.shipment.*;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties = {
  "spring.datasource.url=jdbc:h2:mem:summary;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
  "desk.shipment-cache.enabled=true", "desk.shipment-cache.second-delete-delay=1h",
  "desk.lookup-ms=3600000", "desk.scan-ms=3600000", "desk.arrival-ms=3600000",
  "desk.sheet-ms=3600000", "desk.ai=false", "desk.smtp=false", "desk.mq=false"
})
class ShipmentSummaryCacheTest {

  @Autowired ShipmentSummaryCache cache;
  @Autowired ShipmentService shipments;
  @Autowired ShipmentMapper mapper;
  @Autowired NoticeService notices;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired ReplyService replies;
  @Autowired ImportBatchService imports;
  @Autowired TransactionTemplate tx;
  @Autowired ObjectMapper json;
  @MockBean StringRedisTemplate redis;
  @MockBean PortLookup ports;

  private final Map<String, String> data = new HashMap<>();
  private final LocalDate eta = LocalDate.of(2030, 1, 1);
  private final LocalDate receipt = eta.plusDays(2);
  private final String email = "ops@example.invalid";
  private final String prefix = "harbordesk:shipment:summary:";
  private final RedisConnectionFailureException down = new RedisConnectionFailureException("offline");
  private ValueOperations<String, String> values;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void fakeRedis() {
    values = mock(ValueOperations.class);
    when(redis.opsForValue()).thenReturn(values);
    when(values.get(anyString())).thenAnswer(call -> data.get(call.getArgument(0)));
    doAnswer(call -> data.put(call.getArgument(0), call.getArgument(1)))
      .when(values).set(anyString(), anyString(), any(Duration.class));
    when(redis.delete(anyString())).thenAnswer(call -> data.remove(call.getArgument(0)) != null);
  }

  private String create() {
    String id = Ids.newId();
    shipments.create(List.of(new NewShipment(id, "ABCD1234567", "Acme", email, "W182", eta, LookupState.FOUND)), "op");
    return id;
  }

  @Test
  void fillsOnlyOncePerVoyageAndNeverExtendsTtl() throws Exception {
    String id = create();
    ShipmentSnapshot first = cache.get(id);
    assertEquals(new ShipmentSnapshot(id, "ABCD1234567", "Acme", "W182", eta, null, null, 0), first);
    assertEquals(first, json.readValue(data.get(prefix + id), ShipmentSnapshot.class));
    assertEquals(first, cache.get(id));
    var ttl = ArgumentCaptor.forClass(Duration.class);
    verify(values).set(eq(prefix + id), anyString(), ttl.capture());
    assertTrue(ttl.getValue().toMillis() >= 1800000 && ttl.getValue().toMillis() <= 2100000);
    assertNotEquals(first, cache.get(create()));
    assertEquals(404, assertThrows(ResponseStatusException.class, () -> cache.get("absent")).getStatusCode().value());
    assertFalse(data.containsKey(prefix + "absent"));
  }

  @Test
  void onlyCommitEvicts() {
    String id = create();
    var before = cache.get(id);
    tx.executeWithoutResult(status -> {
      shipments.updateEta(id, receipt, 0);
      verify(redis, never()).delete(anyString());
      assertEquals(receipt, cache.get(id).eta());
      verify(values, times(1)).set(eq(prefix + id), anyString(), any(Duration.class));
      status.setRollbackOnly();
    });
    verify(redis, never()).delete(anyString());
    assertEquals(before, cache.get(id));
    shipments.updateEta(id, receipt, 0);
    verify(redis).delete(prefix + id);
    assertEquals(receipt, cache.get(id).eta());
  }

  @Test
  void replyAndManualConfirmationChangeStateWithoutChangingRevision() {
    String id = create();
    cache.get(id);
    String notice = notices.createNotice(List.of(id), receipt);
    assertEquals(PENDING, cache.get(id).confirmationState());
    assertEquals(receipt, cache.get(id).receiptDate());
    dispatcher.deliver(notice);
    replies.apply(notice, new IncomingReply(Ids.newId(), email, "ABCD1234567: 确认 " + receipt));
    assertEquals(CONFIRMED, cache.get(id).confirmationState());
    assertEquals(1, cache.get(id).revision());

    String next = notices.createNotice(List.of(id), receipt.plusDays(1));
    assertEquals(PENDING, cache.get(id).confirmationState());
    assertEquals(receipt.plusDays(1), cache.get(id).receiptDate());
    dispatcher.deliver(next);
    notices.confirm(shipments.detail(id).history().getFirst().id(), "电话确认");
    assertEquals(CONFIRMED, cache.get(id).confirmationState());
    shipments.updateEta(id, receipt.plusDays(2), 2);
    assertNull(cache.get(id).confirmationState());
    assertNull(cache.get(id).receiptDate());
  }

  @Test
  void cancellationClearsEveryItemAndTerminalMoveRequiresANewPlan() {
    String a = create(), b = create();
    String notice = notices.createNotice(List.of(a, b), receipt);
    shipments.updateEta(a, eta.plusDays(1), 1);
    assertEquals(PENDING, cache.get(a).confirmationState());
    assertEquals(PENDING, cache.get(b).confirmationState());
    dispatcher.deliver(notice);
    for (String id : List.of(a, b)) {
      assertNull(cache.get(id).receiptDate());
      assertNull(cache.get(id).confirmationState());
    }
    notices.createNotice(List.of(a), receipt);
    assertEquals(PENDING, cache.get(a).confirmationState());
    assertThrows(ResponseStatusException.class, () -> shipments.updateTerminal(a, "T718", eta, 2));
    shipments.updateTerminal(a, "T718", eta, 3);
    assertEquals("T718", cache.get(a).terminal());
    assertNull(cache.get(a).receiptDate());
    assertNull(cache.get(a).confirmationState());
  }

  @Test
  void refreshAlwaysUsesThePortAndInvalidatesEvenARevisionOnlyChange() throws Exception {
    String id = create();
    var row = new SheetRow(id, "ABCD1234567", "Acme", email, "W182", eta);
    when(ports.lookup(row)).thenReturn(
      new TrackingResult(LookupState.FOUND, receipt),
      new TrackingResult(LookupState.NO_ETA, null)
    );
    cache.get(id);
    for (int revision = 1; revision <= 2; revision++) {
      imports.submit(Ids.newId(), List.of(row), "op");
      imports.processPendingLines();
      assertEquals(revision, cache.get(id).revision());
      assertEquals(receipt, cache.get(id).eta());
    }
    verify(ports, times(2)).lookup(row);
  }

  @Test
  void readAndFillFailuresStillReturnDatabaseValues() {
    String id = create();
    when(values.get(prefix + id)).thenThrow(down).thenReturn("{broken");
    assertEquals(eta, cache.get(id).eta());
    doThrow(down).when(values).set(anyString(), anyString(), any(Duration.class));
    assertEquals(eta, cache.get(id).eta());
    verify(values).set(eq(prefix + id), anyString(), any(Duration.class));
  }

  @Test
  void delayedPassRetriesBothDeletesWithoutBlockingTheWriter() {
    TaskScheduler scheduler = mock(TaskScheduler.class);
    var subject = new ShipmentSummaryCache(mapper, redis, json, scheduler, true,
      Duration.ofMinutes(30), Duration.ZERO, Duration.ofSeconds(1));
    String key = prefix + "retry";
    when(redis.delete(key)).thenThrow(down).thenThrow(down).thenReturn(true);
    subject.afterCommit(new ShipmentChanged("retry"));
    var job = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler).schedule(job.capture(), any(Instant.class));
    verify(redis).delete(key);
    job.getValue().run();
    verify(scheduler, times(2)).schedule(job.capture(), any(Instant.class));
    job.getValue().run();
    verify(redis, times(3)).delete(key);
  }
}
