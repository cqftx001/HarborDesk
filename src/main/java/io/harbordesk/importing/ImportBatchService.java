package io.harbordesk.importing;

import static io.harbordesk.common.web.ApiErrors.badRequest;
import static io.harbordesk.common.web.ApiErrors.hasText;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.Shipment;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.shipment.ShipmentService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Imports sheet rows in the background. submit() only records the batch; a scheduled job looks
 * each row up at its terminal and creates or updates the shipment, one row per transaction.
 */
@Service
public class ImportBatchService {

  private static final Logger log = LoggerFactory.getLogger(ImportBatchService.class);
  private static final Duration TRACKING_CACHE_TTL = Duration.ofMinutes(3);

  private final ImportBatchMapper batches;
  private final ShipmentMapper shipments;
  private final ShipmentService shipmentService;
  private final AccountDirectory accounts;
  private final CargoSheetClient sheet;
  private final TrackingClient tracking;
  private final StringRedisTemplate redis;
  private final TransactionTemplate tx;
  private final ObjectMapper json;

  public ImportBatchService(
    ImportBatchMapper batches,
    ShipmentMapper shipments,
    ShipmentService shipmentService,
    AccountDirectory accounts,
    CargoSheetClient sheet,
    TrackingClient tracking,
    StringRedisTemplate redis,
    TransactionTemplate tx,
    ObjectMapper json
  ) {
    this.batches = batches;
    this.shipments = shipments;
    this.shipmentService = shipmentService;
    this.accounts = accounts;
    this.sheet = sheet;
    this.tracking = tracking;
    this.redis = redis;
    this.tx = tx;
    this.json = json;
  }

  /**
   * Records a batch. The batch id is an idempotency key: resubmitting the same rows returns the
   * same batch, and reusing the id for different rows is rejected.
   */
  @Transactional
  public String submit(String batchId, List<SheetRow> rows, String operator) throws Exception {
    if (
      !hasText(batchId, 100) || rows == null || rows.isEmpty() || rows.size() > 300
    ) throw badRequest("批次需有编号和 1–300 行");
    Optional<String> previousOperator = batches.findOperator(batchId);
    if (previousOperator.isPresent()) {
      if (!operator.equals(previousOperator.get())) throw badRequest("批次号冲突");
      var saved = batches.findLines(batchId);
      if (saved.size() != rows.size()) throw badRequest("批次号对应不同输入");
      for (SheetRow row : rows) {
        String payload = json.writeValueAsString(row);
        if (
          saved.stream().noneMatch(s -> payload.equals(s.payload()))
        ) throw badRequest("批次号对应不同输入");
      }
      return batchId;
    }
    var seen = new HashSet<String>();
    var lines = new ArrayList<ImportBatchMapper.SavedLine>();
    for (SheetRow row : rows) {
      if (
        row == null || !hasText(row.id(), 100) || !seen.add(row.id())
      ) throw badRequest("运输编号缺失或重复");
      lines.add(new ImportBatchMapper.SavedLine(row.id(), json.writeValueAsString(row)));
    }
    batches.insertBatch(batchId, operator);
    batches.insertPendingLines(batchId, lines);
    return batchId;
  }

  public List<ImportLine> progress(String batchId) {
    return batches.findProgress(batchId);
  }

  @Scheduled(fixedDelayString = "${desk.lookup-ms:1000}")
  public void processPendingLines() {
    for (var line : batches.findPending(10)) {
      try {
        SheetRow row = json.readValue(line.payload(), SheetRow.class);
        Optional<Shipment> existing = shipments.findById(row.id());
        TrackingResult result = lookupWithCache(row);
        tx.executeWithoutResult(status -> {
          applyLine(row, result, existing, line.operator());
          batches.finishLine(line.batchId(), line.shipmentId(), result.state().name(), null);
        });
      } catch (Exception e) {
        batches.finishLine(
          line.batchId(),
          line.shipmentId(),
          "ERROR",
          "数据源或记录发生变化，请核对后重试"
        );
      }
    }
  }

  private void applyLine(
    SheetRow row,
    TrackingResult result,
    Optional<Shipment> existing,
    String operator
  ) {
    var newShipment = new NewShipment(
      row.id(),
      row.container(),
      row.customer(),
      row.recipient(),
      row.terminal(),
      result.eta(),
      result.state()
    );
    int inserted = shipmentService.create(List.of(newShipment), operator);
    if (inserted == 1 && row.owner() != null && !row.owner().isBlank()) {
      accounts.requireActive(row.owner());
      shipments.updateOwner(row.id(), row.owner());
    }
    if (inserted == 0 && existing.isPresent()) {
      int revision = existing.get().revision();
      // A known shipment: refresh its ETA, which may supersede a plan already sent.
      if (result.eta() != null) shipmentService.updateEta(row.id(), result.eta(), revision);
      else shipments.updateLookupState(row.id(), result.state(), revision);
    }
  }

  /** Caches successful lookups for three minutes so re-imports do not hit the terminal again. */
  private TrackingResult lookupWithCache(SheetRow row) throws Exception {
    String key =
      "harbordesk:tracking:" + row.terminal() + ":" + row.id() + ":" + row.container();
    try {
      String hit = redis.opsForValue().get(key);
      if (hit != null) return json.readValue(hit, TrackingResult.class);
    } catch (Exception ignored) {
      // Redis down: fall through to a live lookup.
    }
    TrackingResult result = tracking.lookup(row);
    if (result.state() == LookupState.FOUND) {
      try {
        redis.opsForValue().set(key, json.writeValueAsString(result), TRACKING_CACHE_TTL);
      } catch (Exception ignored) {
        // Cache is optional.
      }
    }
    return result;
  }

  public void syncSheetNow() throws Exception {
    sheet.writeStatus(shipments.findAllSummaries(), true);
  }

  @Scheduled(fixedDelay = 60000, initialDelay = 60000)
  public void syncSheetPeriodically() {
    if (!sheet.connected()) return;
    try {
      sheet.writeStatus(shipments.findAllSummaries(), false);
    } catch (Exception e) {
      log.warn("Sheet status sync pending: {}", e.getClass().getSimpleName());
    }
  }
}
