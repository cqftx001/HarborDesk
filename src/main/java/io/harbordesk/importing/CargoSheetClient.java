package io.harbordesk.importing;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.shipment.ShipmentSummary;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Google Sheets REST client. Reads input rows from "Cargo" and writes status to "DeskStatus",
 * a page the system owns. The database stays the source of truth.
 */
@Component
public class CargoSheetClient {

  private final ObjectMapper json;
  private final String sheetId;
  private final String token;
  private final boolean demo;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .build();
  private String lastExport;

  public CargoSheetClient(
    ObjectMapper json,
    @Value("${GOOGLE_SHEET_ID:}") String sheetId,
    @Value("${GOOGLE_ACCESS_TOKEN:}") String token,
    @Value("${desk.demo}") boolean demo
  ) {
    this.json = json;
    this.sheetId = sheetId;
    this.token = token;
    this.demo = demo;
  }

  public boolean connected() {
    return !sheetId.isBlank() && !token.isBlank();
  }

  /** Rows to import. Without a sheet in demo mode, four sample rows (the last has no ETA). */
  public List<SheetRow> preview() throws Exception {
    if (!connected()) {
      if (!demo) throw badRequest("请配置 Google Sheet 和访问令牌");
      LocalDate day = LocalDate.now().plusDays(1);
      return List.of(
        sample(1, "W182", day),
        sample(2, "W182", day),
        sample(3, "Y309", day),
        sample(4, "Y309", null)
      );
    }
    JsonNode grid = call(
      HttpRequest.newBuilder(range("Cargo!A2:H302"))
        .header("Authorization", "Bearer " + token)
        .timeout(Duration.ofSeconds(12))
        .GET()
        .build()
    ).path("values");
    List<SheetRow> rows = new ArrayList<>();
    for (JsonNode r : grid) {
      if (r.isEmpty()) continue;
      if (r.size() < 5) throw badRequest("Cargo 表缺少必填列");
      String date = r.path(5).asText("");
      rows.add(
        new SheetRow(
          r.get(0).asText(),
          r.get(1).asText(),
          r.get(2).asText(),
          r.get(3).asText(),
          r.get(4).asText(),
          date.isBlank() ? null : LocalDate.parse(date),
          r.path(7).asText(null)
        )
      );
    }
    if (rows.size() > 300) throw badRequest("首版每批最多 300 行");
    return rows;
  }

  /** Writes the ledger to DeskStatus. Skips the write when nothing changed unless forced. */
  public synchronized void writeStatus(List<ShipmentSummary> ledger, boolean force)
    throws Exception {
    if (!connected()) throw badRequest("请先配置目标 Google Sheet");
    List<List<String>> values = new ArrayList<>();
    values.add(List.of("运输编号", "柜号", "客户", "负责人", "ETA", "确认状态", "改期提示"));
    for (ShipmentSummary s : ledger) {
      values.add(
        List.of(
          s.id(),
          s.container(),
          s.customer(),
          text(s.ownerName()),
          text(s.eta()),
          text(s.confirmationState()),
          text(s.changeNote())
        )
      );
    }
    String export = json.writeValueAsString(Map.of("values", values));
    if (!force && export.equals(lastExport)) return;
    call(
      HttpRequest.newBuilder(URI.create(range("DeskStatus!A1") + "?valueInputOption=RAW"))
        .timeout(Duration.ofSeconds(15))
        .header("Authorization", "Bearer " + token)
        .header("Content-Type", "application/json")
        .PUT(HttpRequest.BodyPublishers.ofString(export))
        .build()
    );
    lastExport = export;
  }

  private static String text(Object value) {
    return Objects.toString(value, "");
  }

  private SheetRow sample(int n, String terminal, LocalDate eta) {
    return new SheetRow(
      "DEMO-00" + n,
      "DEMO000000" + n,
      "Pacific Imports",
      "ops@example.invalid",
      terminal,
      eta
    );
  }

  private URI range(String a1) {
    return URI.create(
      "https://sheets.googleapis.com/v4/spreadsheets/" +
      sheetId +
      "/values/" +
      URLEncoder.encode(a1, StandardCharsets.UTF_8)
    );
  }

  private JsonNode call(HttpRequest request) throws Exception {
    var response = client.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() / 100 != 2) throw new IllegalStateException(
      "数据源 HTTP " + response.statusCode()
    );
    return json.readTree(response.body());
  }
}
