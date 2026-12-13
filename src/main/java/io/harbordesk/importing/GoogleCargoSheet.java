package io.harbordesk.importing;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The "Cargo" page of a Google Sheet, through Google's Sheets MCP server. Columns A:I are id,
 * container, customer, email, terminal, ETA, alias, owner, status; row 1 is the header.
 */
class GoogleCargoSheet implements CargoSheet {

  private static final int MAX_ROWS = 300;

  private final ObjectMapper json;
  private final String server;
  private final String sheetId;
  private final String token;
  private McpSyncClient client;

  GoogleCargoSheet(ObjectMapper json, String server, String sheetId, String token) {
    this.json = json;
    this.server = server;
    this.sheetId = sheetId;
    this.token = token;
  }

  @Override
  public List<SheetLine> read() {
    List<SheetLine> lines = new ArrayList<>();
    for (JsonNode r : values("Cargo!A2:I" + (MAX_ROWS + 2))) {
      if (r.path(0).asText("").isBlank()) continue;
      if (r.size() < 5) throw badRequest("Cargo 表缺少必填列：" + r.path(0).asText());
      var row = new SheetRow(
        r.get(0).asText(),
        r.get(1).asText(),
        r.get(2).asText(),
        r.get(3).asText(),
        r.get(4).asText(),
        date(r),
        text(r, 7)
      );
      lines.add(new SheetLine(row, text(r, 6), text(r, 8)));
    }
    if (lines.size() > MAX_ROWS) throw badRequest("表格最多 " + MAX_ROWS + " 行");
    return lines;
  }

  /** Finds the row by shipment id every time: operators sort and insert rows while we work. */
  @Override
  public void write(String shipmentId, LocalDate eta, String status) {
    JsonNode ids = values("Cargo!A1:A" + (MAX_ROWS + 2));
    for (int i = 1; i < ids.size(); i++) {
      if (!shipmentId.equals(ids.get(i).path(0).asText())) continue;
      // F = ETA, I = status. The server skips nulls, so G and H stay as the operator left them.
      List<Object> cells = Arrays.asList(eta == null ? null : eta.toString(), null, null, status);
      call(
        "update_values",
        Map.of(
          "spreadsheetId",
          sheetId,
          "range",
          "Cargo!F" + (i + 1) + ":I" + (i + 1),
          "values",
          List.of(cells)
        )
      );
      return;
    }
    throw badRequest("表格里没有这一行：" + shipmentId);
  }

  @Override
  public boolean connected() {
    return true;
  }

  private static String text(JsonNode row, int column) {
    String value = row.path(column).asText("");
    return value.isBlank() ? null : value;
  }

  private static LocalDate date(JsonNode row) {
    String value = text(row, 5);
    try {
      return value == null ? null : LocalDate.parse(value);
    } catch (DateTimeParseException e) {
      throw badRequest("ETA 请写成 2027-01-15 的格式：" + row.get(0).asText());
    }
  }

  private JsonNode values(String range) {
    return call("get_values", Map.of("spreadsheetId", sheetId, "range", range)).path("values");
  }

  private synchronized JsonNode call(String tool, Map<String, Object> arguments) {
    try {
      if (client == null) client = connect();
      CallToolResult result = client.callTool(new CallToolRequest(tool, arguments));
      String text = result.content().stream()
        .filter(TextContent.class::isInstance)
        .map(c -> ((TextContent) c).text())
        .findFirst()
        .orElse("{}");
      if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException(
        "Sheets MCP " + tool + ": " + text
      );
      JsonNode structured = json.valueToTree(result.structuredContent());
      return structured != null && structured.isObject() ? structured : json.readTree(text);
    } catch (Exception e) {
      close(); // the next call starts a new session
      throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
    }
  }

  private McpSyncClient connect() {
    int path = server.indexOf('/', server.indexOf("://") + 3);
    var transport = HttpClientStreamableHttpTransport.builder(server.substring(0, path))
      .endpoint(server.substring(path))
      .customizeRequest(r -> r.header("Authorization", "Bearer " + token))
      .connectTimeout(Duration.ofSeconds(5))
      .build();
    McpSyncClient opened = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(15)).build();
    try {
      opened.initialize();
      return opened;
    } catch (RuntimeException e) {
      opened.close();
      throw e;
    }
  }

  @PreDestroy
  synchronized void close() {
    if (client != null) client.close();
    client = null;
  }
}
