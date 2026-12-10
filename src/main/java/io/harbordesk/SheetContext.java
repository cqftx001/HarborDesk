package io.harbordesk;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The model can request context only for the notice already selected by the operator. */
@Component
class SheetContext {

  private final ObjectMapper json;
  private final String sheet, token;
  private final HttpClient client = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(4))
    .build();

  SheetContext(
    ObjectMapper json,
    @Value("${GOOGLE_SHEET_ID:}") String sheet,
    @Value("${GOOGLE_MCP_READ_TOKEN:}") String token
  ) {
    this.json = json;
    this.sheet = sheet;
    this.token = token;
  }

  boolean enabled() {
    return !sheet.isBlank() && !token.isBlank();
  }

  class NoticeLookup {

    private final List<Map<String, Object>> items;
    boolean used;

    NoticeLookup(List<Map<String, Object>> items) {
      this.items = items;
    }

    @Tool(
      description = "Look up customer aliases and current terminal for this notice's containers when the reply uses an unknown reference. Current sheet data may differ from original notice."
    )
    public List<Map<String, String>> lookupNoticeReferences() throws Exception {
      if (used) return List.of();
      used = true;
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
          Map.of("spreadsheetId", sheet, "range", "Cargo!A2:G301")
        )
      );
      var http = HttpRequest.newBuilder(
        URI.create("https://sheetsmcp.googleapis.com/mcp/v1")
      )
        .timeout(Duration.ofSeconds(10))
        .header("Authorization", "Bearer " + token)
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .POST(
          HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request))
        )
        .build();
      var response = client.send(http, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) throw new IllegalStateException(
        "MCP read failed"
      );
      String body = response.body();
      if (
        response
          .headers()
          .firstValue("content-type")
          .orElse("")
          .contains("event-stream")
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
      List<Map<String, String>> matches = new ArrayList<>();
      for (var row : data.path("values")) {
        for (var item : items) {
          if (
            row.path(0).asText().equals(item.get("shipment_id")) &&
            row.path(1).asText().equals(item.get("container")) &&
            row.path(2).asText().equals(item.get("customer"))
          ) matches.add(
            Map.of(
              "container",
              item.get("container").toString(),
              "terminal",
              row.path(4).asText(),
              "alias",
              row.path(6).asText()
            )
          );
        }
      }
      return matches;
    }
  }
}
