package io.harbordesk;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.common.util.Ids;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.shipment.ShipmentService;
import io.harbordesk.shipment.ShipmentSnapshot;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Opt in only on disposable PostgreSQL (pg_stat_statements) and Redis. See docs/shipment-cache.md. */
@EnabledIfSystemProperty(named = "summary.bench", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
  "spring.datasource.url=${bench.db}", "spring.datasource.username=${bench.user}",
  "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=${bench.redis}",
  "desk.shipment-cache.enabled=${bench.cache}", "desk.demo=true",
  "desk.lookup-ms=3600000", "desk.scan-ms=3600000", "desk.arrival-ms=3600000",
  "desk.sheet-ms=3600000", "desk.ai=false", "desk.smtp=false", "desk.mq=false", "desk.sheet.id="
})
class ShipmentCacheBenchTest {

  @Autowired ShipmentService shipments;
  @Autowired ShipmentMapper mapper;
  @Autowired StringRedisTemplate redis;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper json;
  @LocalServerPort int port;
  @Value("${desk.shipment-cache.enabled}") boolean enabled;

  @Value("${desk.shipment-cache.second-delete-delay}") Duration delay;

  private static final LocalDate ETA = LocalDate.of(2030, 1, 1);
  private static final String PREFIX = "harbordesk:shipment:summary:";

  private List<String> create(int count) {
    var rows = IntStream.range(0, count).mapToObj(i ->
      new NewShipment(Ids.newId(), "BENCH" + i, "Acme", "op@example.invalid", "W182", ETA, LookupState.FOUND)
    ).toList();
    shipments.create(rows, "operator");
    return rows.stream().map(NewShipment::id).toList();
  }

  private long queries() {
    return db.queryForObject("""
      select coalesce(sum(calls),0) from pg_stat_statements
      where dbid=(select oid from pg_database where datname=current_database())
      and query like 'select s.id as shipment_id,s.container,s.customer,s.terminal,s.eta,%'
      """, Long.class);
  }

  @Test
  void hotReads() throws Exception {
    String url = "http://127.0.0.1:" + port + "/api/";
    try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
      var login = HttpRequest.newBuilder(URI.create(url + "auth/login"))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString("""
          {"identifier":"operator","password":"HarborDemo123"}
          """)).build();
      var response = client.send(login, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode());
      String token = json.readTree(response.body()).at("/data/accessToken").asText();
      var ids = create(24);
      var requests = ids.stream().map(id -> HttpRequest.newBuilder(
        URI.create(url + "shipments/" + id + "/summary"))
        .timeout(Duration.ofSeconds(5)).header("Authorization", "Bearer " + token).build()).toList();
      run(client, requests, 2000);
      redis.delete(ids.stream().map(id -> PREFIX + id).toList());
      long before = queries();
      long[] times = run(client, requests, 10000);
      long sql = queries() - before;
      assertEquals(enabled ? ids.size() : times.length, sql);
      Arrays.sort(times);
      System.out.printf("SUMMARY cache=%s requests=%d sql=%d hits=%d p95=%.3fms%n",
        enabled, times.length, sql, times.length - sql, times[times.length * 95 / 100 - 1] / 1e6);
    }
  }

  private long[] run(HttpClient client, List<HttpRequest> requests, int count) throws Exception {
    long[] times = new long[count];
    try (var pool = Executors.newFixedThreadPool(8)) {
      // Each hot id belongs to one worker, so the first misses never overlap on the same key.
      var jobs = IntStream.range(0, 8).mapToObj(worker -> pool.submit(() -> {
        for (int i = worker; i < count; i += 8) {
          var request = requests.get(i % requests.size());
          long start = System.nanoTime();
          var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
          times[i] = System.nanoTime() - start;
          assertEquals(200, response.statusCode());
          JsonNode body = json.readTree(response.body());
          assertEquals(ETA.toString(), body.path("eta").asText());
        }
        return true;
      })).toList();
      for (var job : jobs) job.get();
    }
    return times;
  }

  @Test
  void staleFill() throws Exception {
    if (!enabled) return;
    // Freeze readers after SELECT. In the control arm perform the same update and just one DEL.
    for (boolean twice : List.of(false, true)) {
      List<String> ids = create(100);
      try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<?>> jobs = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
          String id = ids.get(i);
          String key = PREFIX + id;
          String old = json.writeValueAsString(mapper.findSnapshot(id).orElseThrow());
          if (twice) shipments.updateEta(id, ETA.plusDays(1), 0);
          else {
            mapper.updateEta(id, ETA.plusDays(1), null);
            redis.delete(key);
          }
          int pause = 10 + (i % 10) * 20;
          jobs.add(pool.submit(() -> {
            Thread.sleep(pause);
            redis.opsForValue().set(key, old, Duration.ofMinutes(30));
            return null;
          }));
        }
        for (var job : jobs) job.get();
      }
      Thread.sleep(delay.plusMillis(300));
      int stale = 0;
      for (String id : ids) {
        String value = redis.opsForValue().get(PREFIX + id);
        if (value != null && json.readValue(value, ShipmentSnapshot.class).revision() == 0) stale++;
      }
      // The control arm deliberately poisons Redis. Never leave those entries for later runs.
      redis.delete(ids.stream().map(id -> PREFIX + id).toList());
      System.out.printf("STALE double=%s delay=%dms stale=%d/%d%n", twice, delay.toMillis(), stale, ids.size());
      if (!twice) assertEquals(ids.size(), stale);
      else if (delay.toMillis() >= 1000) assertEquals(0, stale);
    }
  }
}
