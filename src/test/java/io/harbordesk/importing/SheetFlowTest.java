package io.harbordesk.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.ArrivalNotifier;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.shipment.ShipmentService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;

/** The whole path over the sample sheet: ETA, email, deadline, status written back. */
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:sheet-flow;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.sheet-ms=3600000",
    "desk.followup=PT0S",
    "desk.demo=true",
    "desk.sheet.id=",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class SheetFlowTest {

  @Autowired CargoSheet sheet;
  @Autowired SheetSync sync;
  @Autowired ImportBatchService imports;
  @Autowired ArrivalNotifier arrivals;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired NoticeService notices;
  @Autowired ShipmentService shipments;
  @Autowired ShipmentMapper ledger;
  @Autowired JdbcTemplate db;
  @SpyBean PortLookup ports;

  final LocalDate today = LocalDate.now();

  @Test
  void arrivingContainersAreFollowedUpAndTheSheetShowsIt() throws Exception {
    sheet.write("DEMO-001", today.plusDays(1), null);
    sheet.write("DEMO-002", today.plusDays(2), null);
    sheet.write("DEMO-004", today.plusDays(10), null); // too far away to ask yet
    imports.submit(Ids.newId(), sheet.read().stream().map(SheetLine::row).limit(4).toList(), "operator");
    imports.processPendingLines();
    sync.sync();
    assertStatus("DEMO-001", "待通知");
    assertStatus("DEMO-003", "查询失败");
    assertStatus("DEMO-005", null); // never imported: not ours to touch

    arrivals.notifyArrivals();
    arrivals.notifyArrivals(); // nothing left to ask
    assertThat(count("select count(*) from notice")).isEqualTo(1);
    assertThat(count("select count(*) from confirmation")).isEqualTo(2);
    var first = ledger.findById("DEMO-001").orElseThrow();
    assertThat(first.receiptDate()).isEqualTo(today.plusDays(3)); // the day after the later one
    sync.sync();
    assertStatus("DEMO-001", "待发送");
    assertStatus("DEMO-004", "待通知");

    String notice = db.queryForObject("select id from notice", String.class);
    dispatcher.deliver(notice);
    sync.sync();
    assertStatus("DEMO-002", "待回复");
    notices.confirm(confirmation("DEMO-002"), "ok");
    dispatcher.markOverdue(notice);
    sync.sync();
    assertStatus("DEMO-001", "超时未确认");
    assertStatus("DEMO-002", "已确认");

    // The ship is late: the old plan is void and the customer is asked again by itself.
    int revision = ledger.findById("DEMO-002").orElseThrow().revision();
    shipments.updateEta("DEMO-002", today.plusDays(30), revision);
    sync.sync();
    assertStatus("DEMO-002", "需重新安排");
    assertThat(line("DEMO-002").row().eta()).isEqualTo(today.plusDays(30));
    arrivals.notifyArrivals();
    assertThat(count("select count(*) from notice")).isEqualTo(1); // a month away again

    sheet.write("DEMO-001", null, "随手改的"); // a hand-edited status is put back
    assertThat(sync.sync()).isEqualTo(1);
    assertStatus("DEMO-001", "超时未确认");
    assertThat(sync.sync()).isZero();
  }

  /** A lookup takes seconds. If an operator corrects the ETA meanwhile, the page's older date loses. */
  @Test
  void anEtaCorrectedDuringTheLookupIsKept() throws Exception {
    var row = new SheetRow("RACE-1", "RACE0000001", "Acme", "a@example.invalid", "W182", today.plusDays(20));
    imports.submit(Ids.newId(), List.of(row), "operator");
    imports.processPendingLines();
    doAnswer(call -> {
      int revision = ledger.findById("RACE-1").orElseThrow().revision();
      shipments.updateEta("RACE-1", today.plusDays(25), revision);
      return new TrackingResult(LookupState.FOUND, today.plusDays(21));
    }).when(ports).lookup(any());
    String batch = imports.submit(Ids.newId(), List.of(row), "operator");
    imports.processPendingLines();
    assertThat(ledger.findById("RACE-1").orElseThrow().eta()).isEqualTo(today.plusDays(25));
    assertThat(imports.progress(batch).getFirst().result()).isEqualTo("ERROR"); // shown as 需人工核对
  }

  private void assertStatus(String id, String expected) {
    assertThat(line(id).status()).as(id).isEqualTo(expected);
  }

  private SheetLine line(String id) {
    return sheet.read().stream().filter(l -> l.row().id().equals(id)).findFirst().orElseThrow();
  }

  private String confirmation(String shipment) {
    return db.queryForObject("select id from confirmation where shipment_id=?", String.class, shipment);
  }

  private int count(String sql) {
    return db.queryForObject(sql, Integer.class);
  }
}
