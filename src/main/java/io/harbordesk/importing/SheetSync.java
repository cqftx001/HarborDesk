package io.harbordesk.importing;

import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.shipment.ShipmentSummary;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Brings the sheet's ETA and status in line with the database. It compares and writes only what
 * differs, so a failed write or a hand-edited cell is simply corrected on the next round.
 */
@Component
public class SheetSync {

  private static final Logger log = LoggerFactory.getLogger(SheetSync.class);

  private final CargoSheet sheet;
  private final ShipmentMapper shipments;

  public SheetSync(CargoSheet sheet, ShipmentMapper shipments) {
    this.sheet = sheet;
    this.shipments = shipments;
  }

  @Scheduled(
    fixedDelayString = "${desk.sheet-ms:15000}",
    initialDelayString = "${desk.sheet-ms:15000}"
  )
  public void syncPeriodically() {
    try {
      sync();
    } catch (RuntimeException e) {
      log.warn("Sheet not updated, will try again: {}", e.getMessage());
    }
  }

  /** @return how many rows were written */
  public synchronized int sync() {
    List<SheetLine> lines = sheet.read();
    if (lines.isEmpty()) return 0;
    Map<String, ShipmentSummary> known = shipments
      .findSummaries(lines.stream().map(l -> l.row().id()).toList())
      .stream()
      .collect(Collectors.toMap(ShipmentSummary::id, Function.identity()));
    int written = 0;
    for (SheetLine line : lines) {
      ShipmentSummary s = known.get(line.row().id());
      if (s == null) continue;
      LocalDate eta = s.eta() == null || s.eta().equals(line.row().eta()) ? null : s.eta();
      String status = s.status().label().equals(line.status()) ? null : s.status().label();
      if (eta == null && status == null) continue;
      sheet.write(s.id(), eta, status);
      written++;
    }
    return written;
  }
}
