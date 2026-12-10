package io.harbordesk;

import com.fasterxml.jackson.databind.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class SheetGateway {

  record Entry(
    String id,
    String container,
    String customer,
    String recipient,
    String terminal,
    LocalDate eta,
    String owner
  ) {
    Entry(
      String id,
      String container,
      String customer,
      String recipient,
      String terminal,
      LocalDate eta
    ) {
      this(id, container, customer, recipient, terminal, eta, null);
    }
  }

  record Lookup(String state, LocalDate eta) {}

  private final ObjectMapper json;
  private final String sheet, token, tracking;
  final boolean demo;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(5))
    .build();

  SheetGateway(
    ObjectMapper json,
    @Value("${GOOGLE_SHEET_ID:}") String sheet,
    @Value("${GOOGLE_ACCESS_TOKEN:}") String token,
    @Value("${TRACKING_ENDPOINT:}") String tracking,
    @Value("${desk.demo}") boolean demo
  ) {
    this.json = json;
    this.sheet = sheet;
    this.token = token;
    this.tracking = tracking;
    this.demo = demo;
  }

  private URI range(String a1) {
    return URI.create(
      "https://sheets.googleapis.com/v4/spreadsheets/" +
        sheet +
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

  List<Entry> preview() throws Exception {
    if (sheet.isBlank() || token.isBlank()) {
      if (!demo) throw Operations.bad("请配置 Google Sheet 和访问令牌");
      LocalDate day = LocalDate.now().plusDays(1);
      return List.of(
        example(1, "W182", day),
        example(2, "W182", day),
        example(3, "Y309", day),
        example(4, "Y309", null)
      );
    }
    var grid = call(
      HttpRequest.newBuilder(range("Cargo!A2:H302"))
        .header("Authorization", "Bearer " + token)
        .timeout(Duration.ofSeconds(12))
        .GET()
        .build()
    ).path("values");
    List<Entry> result = new ArrayList<>();
    for (var r : grid) {
      if (r.isEmpty()) continue;
      if (r.size() < 5) throw Operations.bad("Cargo 表缺少必填列");
      String date = r.path(5).asText("");
      result.add(
        new Entry(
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
    if (result.size() > 300) throw Operations.bad("首版每批最多 300 行");
    return result;
  }

  private Entry example(int n, String terminal, LocalDate day) {
    return new Entry(
      "DEMO-00" + n,
      "DEMO000000" + n,
      "Pacific Imports",
      "ops@example.invalid",
      terminal,
      day
    );
  }

  Lookup lookup(Entry row) throws Exception {
    if (tracking.isBlank()) {
      if (demo && row.id().startsWith("DEMO-")) return new Lookup(
        row.eta() == null ? "NO_ETA" : "FOUND",
        row.eta()
      );
      return new Lookup("UNAVAILABLE", null);
    }
    var uri = URI.create(
      tracking +
        "?container=" +
        URLEncoder.encode(row.container(), StandardCharsets.UTF_8) +
        "&terminal=" +
        URLEncoder.encode(row.terminal(), StandardCharsets.UTF_8)
    );
    var r = call(
      HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build()
    );
    if (!r.path("found").isBoolean()) throw new IllegalStateException(
      "来源响应缺少 found"
    );
    if (!r.get("found").asBoolean()) return new Lookup("NOT_FOUND", null);
    String eta = r.path("eta").asText("");
    return eta.isBlank()
      ? new Lookup("NO_ETA", null)
      : new Lookup("FOUND", LocalDate.parse(eta));
  }

  boolean connected() {
    return !sheet.isBlank() && !token.isBlank();
  }

  private String lastExport;

  synchronized void sync(Operations ops) throws Exception {
    sync(ops, true);
  }

  synchronized void sync(Operations ops, boolean force) throws Exception {
    if (sheet.isBlank() || token.isBlank()) throw Operations.bad(
      "请先配置目标 Google Sheet"
    );
    List<List<String>> values = new ArrayList<>();
    values.add(
      List.of(
        "运输编号",
        "柜号",
        "客户",
        "负责人",
        "ETA",
        "确认状态",
        "改期提示"
      )
    );
    for (var s : ops.jdbc().queryForList(
      """
      select s.*,c.state from shipment s left join confirmation c on c.shipment_id=s.id and c.state<>'SUPERSEDED' order by s.id
      """
    ))
      values.add(
        List.of(
          "id",
          "container",
          "customer",
          "owner_name",
          "eta",
          "state",
          "change_note"
        )
          .stream()
          .map(k -> Objects.toString(s.get(k), ""))
          .toList()
      );
    String export = json.writeValueAsString(Map.of("values", values));
    if (!force && export.equals(lastExport)) return;
    call(
      HttpRequest.newBuilder(
        URI.create(range("DeskStatus!A1").toString() + "?valueInputOption=RAW")
      )
        .timeout(Duration.ofSeconds(15))
        .header("Authorization", "Bearer " + token)
        .header("Content-Type", "application/json")
        .PUT(HttpRequest.BodyPublishers.ofString(export))
        .build()
    );
    lastExport = export;
  }
}
