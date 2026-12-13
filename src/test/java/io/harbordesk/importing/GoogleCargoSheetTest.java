package io.harbordesk.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Real MCP traffic against a stand-in with the two documented Sheets tools over a list of rows. */
class GoogleCargoSheetTest {

  @TempDir Path dir;
  final ObjectMapper json = new ObjectMapper();
  final List<List<Object>> rows = new ArrayList<>();
  final List<String> writes = new ArrayList<>();
  Tomcat tomcat;
  McpSyncServer server;
  GoogleCargoSheet sheet;
  boolean failing;

  @BeforeEach
  void start() throws Exception {
    rows.add(row("编号", "柜号", "客户", "邮箱", "码头", "ETA", "别名", "负责人", "状态"));
    rows.add(row("S1", "DEMO0000001", "Acme", "a@example.invalid", "W182", "", "一号柜", "operator"));
    rows.add(row("S2", "DEMO0000002", "Acme", "a@example.invalid", "Y309", "2027-01-05", "", "", "待回复"));
    var transport = HttpServletStreamableServerTransportProvider.builder().mcpEndpoint("/mcp/v1").build();
    var schema = new McpSchema.JsonSchema("object", Map.of(), List.of(), true, null, null);
    server = McpServer.sync(transport)
      .serverInfo("sheets", "1")
      .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
      .toolCall(tool("get_values", schema), (exchange, request) -> read(request.arguments()))
      .toolCall(tool("update_values", schema), (exchange, request) -> update(request.arguments()))
      .build();
    tomcat = new Tomcat();
    tomcat.setBaseDir(dir.toString());
    tomcat.setPort(0);
    var context = tomcat.addContext("", dir.toString());
    Tomcat.addServlet(context, "mcp", transport).setAsyncSupported(true);
    context.addServletMappingDecoded("/mcp/*", "mcp");
    var auth = new FilterDef();
    auth.setFilterName("auth");
    auth.setFilter(new TokenCheck());
    auth.setAsyncSupported("true");
    context.addFilterDef(auth);
    var everything = new FilterMap();
    everything.setFilterName("auth");
    everything.addURLPattern("/*");
    context.addFilterMap(everything);
    tomcat.start();
    sheet = open("secret");
  }

  @AfterEach
  void stop() throws Exception {
    sheet.close();
    server.close();
    tomcat.stop();
    tomcat.destroy();
  }

  @Test
  void readsRowsWithAliasOwnerAndStatus() {
    List<SheetLine> lines = sheet.read();
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0).row()).isEqualTo(
      new SheetRow("S1", "DEMO0000001", "Acme", "a@example.invalid", "W182", null, "operator"));
    assertThat(lines.get(0).alias()).isEqualTo("一号柜");
    assertThat(lines.get(1).row().eta()).isEqualTo(LocalDate.of(2027, 1, 5));
    assertThat(lines.get(1).status()).isEqualTo("待回复");
  }

  @Test
  void writesOnlyItsTwoCellsAndFindsARowThatMoved() {
    sheet.read();
    rows.add(1, row("S0", "DEMO0000009", "New", "n@example.invalid", "W182")); // inserted by an operator
    sheet.write("S1", LocalDate.of(2027, 1, 6), "待通知");
    sheet.write("S1", null, "待回复");
    assertThat(writes).containsExactly("Cargo!F3:I3", "Cargo!F3:I3");
    assertThat(rows.get(2)).containsExactly(
      "S1", "DEMO0000001", "Acme", "a@example.invalid", "W182", "2027-01-06", "一号柜", "operator", "待回复");
    assertThatThrownBy(() -> sheet.write("gone", null, "x")).hasMessageContaining("gone");
  }

  @Test
  void anErrorIsReportedAndTheNextCallWorks() {
    failing = true;
    assertThatThrownBy(sheet::read).hasMessageContaining("quota");
    failing = false;
    assertThat(sheet.read()).hasSize(2);
  }

  @Test
  void aWrongTokenFails() {
    var stranger = open("wrong");
    assertThatThrownBy(stranger::read).isInstanceOf(RuntimeException.class);
    stranger.close();
  }

  @Test
  void aDateInAnotherFormatNamesTheRow() {
    rows.get(1).set(5, "1/6/2027");
    assertThatThrownBy(sheet::read).hasMessageContaining("S1").hasMessageContaining("2027-01-15");
  }

  private GoogleCargoSheet open(String token) {
    return new GoogleCargoSheet(
      json, "http://127.0.0.1:" + tomcat.getConnector().getLocalPort() + "/mcp/v1", "sheet-id", token);
  }

  private static McpSchema.Tool tool(String name, McpSchema.JsonSchema schema) {
    return McpSchema.Tool.builder().name(name).inputSchema(schema).build();
  }

  private static List<Object> row(Object... cells) {
    return new ArrayList<>(Arrays.asList(cells));
  }

  private McpSchema.CallToolResult read(Map<String, Object> arguments) {
    if (failing) return new McpSchema.CallToolResult("quota exceeded", true);
    boolean idsOnly = arguments.get("range").toString().startsWith("Cargo!A1:A");
    var values = idsOnly
      ? rows.stream().map(r -> r.subList(0, 1)).toList()
      : rows.subList(1, rows.size());
    try {
      return new McpSchema.CallToolResult(json.writeValueAsString(Map.of("values", values)), false);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** As documented: nulls are skipped. */
  private McpSchema.CallToolResult update(Map<String, Object> arguments) {
    String range = arguments.get("range").toString();
    writes.add(range);
    var target = rows.get(Integer.parseInt(range.replaceAll(".*I", "")) - 1);
    while (target.size() < 9) target.add("");
    var cells = (List<?>) ((List<?>) arguments.get("values")).getFirst();
    for (int i = 0; i < cells.size(); i++) if (cells.get(i) != null) target.set(5 + i, cells.get(i));
    return new McpSchema.CallToolResult("{}", false);
  }

  private static class TokenCheck extends HttpFilter {

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
      request.setCharacterEncoding("UTF-8"); // JSON is UTF-8; servlets assume Latin-1
      if ("Bearer secret".equals(request.getHeader("Authorization"))) chain.doFilter(request, response);
      else response.sendError(401);
    }
  }
}
