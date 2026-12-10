package io.harbordesk.importing;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.shipment.LookupState;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Asks a terminal-tracking adapter for a container's ETA.
 *
 * <p>Contract: GET {TRACKING_ENDPOINT}?container=..&terminal=.. returns
 * {"found":true,"eta":"2027-01-15"}. Without an endpoint, demo rows answer from the sheet.
 */
@Component
public class TrackingClient {

  private final ObjectMapper json;
  private final String endpoint;
  private final boolean demo;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .build();

  public TrackingClient(
    ObjectMapper json,
    @Value("${TRACKING_ENDPOINT:}") String endpoint,
    @Value("${desk.demo}") boolean demo
  ) {
    this.json = json;
    this.endpoint = endpoint;
    this.demo = demo;
  }

  public TrackingResult lookup(SheetRow row) throws Exception {
    if (endpoint.isBlank()) {
      if (demo && row.id().startsWith("DEMO-")) return new TrackingResult(
        row.eta() == null ? LookupState.NO_ETA : LookupState.FOUND,
        row.eta()
      );
      return new TrackingResult(LookupState.UNAVAILABLE, null);
    }
    var uri = URI.create(
      endpoint +
      "?container=" +
      URLEncoder.encode(row.container(), StandardCharsets.UTF_8) +
      "&terminal=" +
      URLEncoder.encode(row.terminal(), StandardCharsets.UTF_8)
    );
    var response = client.send(
      HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
      HttpResponse.BodyHandlers.ofString()
    );
    if (response.statusCode() / 100 != 2) throw new IllegalStateException(
      "数据源 HTTP " + response.statusCode()
    );
    var body = json.readTree(response.body());
    if (!body.path("found").isBoolean()) throw new IllegalStateException("来源响应缺少 found");
    if (!body.get("found").asBoolean()) return new TrackingResult(LookupState.NOT_FOUND, null);
    String eta = body.path("eta").asText("");
    return eta.isBlank()
      ? new TrackingResult(LookupState.NO_ETA, null)
      : new TrackingResult(LookupState.FOUND, LocalDate.parse(eta));
  }
}
