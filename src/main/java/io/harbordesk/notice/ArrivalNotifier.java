package io.harbordesk.notice;

import io.harbordesk.common.util.DeskCalendar;
import io.harbordesk.shipment.Shipment;
import io.harbordesk.shipment.ShipmentMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Asks customers about containers arriving soon: one email per customer, queued like any other. */
@Component
public class ArrivalNotifier {

  private static final Logger log = LoggerFactory.getLogger(ArrivalNotifier.class);
  /** Most containers in one email. */
  private static final int MAX_CONTAINERS = 100;

  private record Customer(String name, String email) {}

  private final ShipmentMapper shipments;
  private final NoticeService notices;
  private final int leadDays;

  public ArrivalNotifier(
    ShipmentMapper shipments,
    NoticeService notices,
    @Value("${desk.notice.lead-days}") int leadDays
  ) {
    this.shipments = shipments;
    this.notices = notices;
    this.leadDays = leadDays;
  }

  @Scheduled(
    fixedDelayString = "${desk.arrival-ms:60000}",
    initialDelayString = "${desk.arrival-ms:60000}"
  )
  public void notifyArrivals() {
    LocalDate today = DeskCalendar.today();
    shipments
      .findArriving(today, today.plusDays(leadDays))
      .stream()
      .collect(Collectors.groupingBy(s -> new Customer(s.customer(), s.recipient())))
      .forEach((customer, arriving) -> {
        List<Shipment> batch = arriving.stream().limit(MAX_CONTAINERS).toList();
        // Proposed receipt: the day after the last of them arrives.
        LocalDate receipt = batch
          .stream()
          .map(Shipment::eta)
          .max(LocalDate::compareTo)
          .orElseThrow()
          .plusDays(1);
        try {
          notices.createNoticeIfStillNeeded(batch.stream().map(Shipment::id).toList(), receipt);
        } catch (RuntimeException e) {
          // One customer's bad row must not hold back the others.
          log.warn("No notice for {}: {}", customer.name(), e.getMessage());
        }
      });
  }
}
