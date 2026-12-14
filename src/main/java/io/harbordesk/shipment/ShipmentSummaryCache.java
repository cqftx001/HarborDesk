package io.harbordesk.shipment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.common.web.ApiErrors;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Read-only shortcut for the desk. Decisions and writes always use the database. */
@Service
public class ShipmentSummaryCache {

  private static final Logger log = LoggerFactory.getLogger(ShipmentSummaryCache.class);
  private static final String PREFIX = "harbordesk:shipment:summary:";

  private final ShipmentMapper shipments;
  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  private final TaskScheduler scheduler;
  private final boolean enabled;
  private final Duration ttl;
  private final Duration jitter;
  private final Duration delay;

  public ShipmentSummaryCache(
    ShipmentMapper shipments,
    StringRedisTemplate redis,
    ObjectMapper json,
    TaskScheduler scheduler,
    @Value("${desk.shipment-cache.enabled}") boolean enabled,
    @Value("${desk.shipment-cache.ttl}") Duration ttl,
    @Value("${desk.shipment-cache.jitter}") Duration jitter,
    @Value("${desk.shipment-cache.second-delete-delay}") Duration delay
  ) {
    if (ttl.toMillis() < 1 || jitter.isNegative() || delay.isNegative()) {
      throw new IllegalArgumentException("Invalid shipment cache durations");
    }
    this.shipments = shipments;
    this.redis = redis;
    this.json = json;
    this.scheduler = scheduler;
    this.enabled = enabled;
    this.ttl = ttl;
    this.jitter = jitter;
    this.delay = delay;
  }

  public ShipmentSnapshot get(String id) {
    // An in-transaction caller must see its own writes and must never cache uncommitted data.
    if (!enabled || TransactionSynchronizationManager.isActualTransactionActive()) return load(id);
    String key = PREFIX + id;
    String value;
    try {
      value = redis.opsForValue().get(key);
    } catch (RuntimeException e) {
      log.warn("Summary read failed for {}: {}", id, e.getMessage());
      return load(id);
    }
    if (value != null) {
      try {
        ShipmentSnapshot hit = json.readValue(value, ShipmentSnapshot.class);
        if (hit != null && id.equals(hit.shipmentId())) return hit;
      } catch (JsonProcessingException e) {
        log.warn("Invalid cached summary for {}", id);
      }
    }

    ShipmentSnapshot fresh = load(id);
    try {
      long extra = ThreadLocalRandom.current().nextLong(jitter.toMillis() + 1);
      redis.opsForValue().set(key, json.writeValueAsString(fresh), ttl.plusMillis(extra));
    } catch (RuntimeException | JsonProcessingException e) {
      log.warn("Summary fill failed for {}: {}", id, e.getMessage());
    }
    return fresh;
  }

  private ShipmentSnapshot load(String id) {
    return shipments.findSnapshot(id).orElseThrow(ApiErrors::notFound);
  }

  @TransactionalEventListener
  public void afterCommit(ShipmentChanged event) {
    if (!enabled) return;
    String key = PREFIX + event.shipmentId();
    delete(key);
    // A reader may still be about to fill from a pre-commit snapshot. This second
    // pass also retries a failed first delete. Retry the second pass once on failure.
    scheduler.schedule(() -> {
      if (!delete(key)) scheduler.schedule(() -> delete(key), Instant.now().plus(delay));
    }, Instant.now().plus(delay));
  }

  private boolean delete(String key) {
    try {
      redis.delete(key);
      return true;
    } catch (RuntimeException e) {
      log.warn("Summary delete failed for {}: {}", key, e.getMessage());
      return false;
    }
  }
}
