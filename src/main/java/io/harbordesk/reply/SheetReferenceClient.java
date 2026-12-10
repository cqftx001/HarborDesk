package io.harbordesk.reply;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Reads the Cargo sheet through Google's read-only Sheets MCP tool (get_values). */
@Component
public class SheetReferenceClient {

  private final ObjectMapper json;
  private final String sheetId;
  private final String token;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(4))
    .build();

  public SheetReferenceClient(
    ObjectMapper json,
    @Value("${GOOGLE_SHEET_ID:}") String sheetId,
    @Value("${GOOGLE_MCP_READ_TOKEN:}") String token
  ) {
    this.json = json;
    this.sheetId = sheetId;
    this.token = token;
  }

  public boolean enabled() {
    return !sheetId.isBlank() && !token.isBlank();
  }

  /** Returns the rows of Cargo!A2:G301 as a JSON array of arrays. */
  public JsonNode readCargoRows() throws Exception {
    var request = Map.of(
      "jsonrpc",
      "2.0",
      "id",
      1,
      "method",
      "tools/call",
      "params",
      Map.of(
        "name",
        "get_values",
        "arguments",
        Map.of("spreadsheetId", sheetId, "range", "Cargo!A2:G301")
      )
    );
    var http = HttpRequest.newBuilder(URI.create("https://sheetsmcp.googleapis.com/mcp/v1"))
      .timeout(Duration.ofSeconds(10))
      .header("Authorization", "Bearer " + token)
      .header("Content-Type", "application/json")
      .header("Accept", "application/json, text/event-stream")
      .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
      .build();
    var response = client.send(http, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) throw new IllegalStateException("MCP read failed");
    String body = response.body();
    if (
      response.headers().firstValue("content-type").orElse("").contains("event-stream")
    ) body = body
      .lines()
      .filter(l -> l.startsWith("data:"))
      .map(l -> l.substring(5).strip())
      .findFirst()
      .orElseThrow();
    var result = json.readTree(body).path("result");
    var data = result.path("structuredContent");
    if (!data.has("values")) data = json.readTree(
      result.path("content").path(0).path("text").asText()
    );
    return data.path("values");
  }
}
