package io.harbordesk.importing;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A headless browser behind the Playwright MCP server, started on first use. The model only gets
 * the tools needed to fill in a form; opening a page stays with the program.
 */
@Component
class BrowserTools {

  private static final Logger log = LoggerFactory.getLogger(BrowserTools.class);
  private static final Set<String> FORM_TOOLS = Set.of(
    "browser_type",
    "browser_click",
    "browser_select_option"
  );

  private final List<String> command;
  private final String origin;
  private McpSyncClient client;
  private List<ToolCallback> formTools;

  BrowserTools(
    @Value("${desk.port.browser}") List<String> command,
    @Value("${desk.port.pages}") String pages
  ) {
    this.command = command;
    URI uri = URI.create(pages.replace("{terminal}", "x"));
    this.origin = uri.getScheme() + "://" + uri.getRawAuthority();
  }

  /** Opens a page and returns what is on it as text. */
  synchronized String open(String url) {
    if (client == null) start();
    call("browser_navigate", Map.of("url", url));
    return snapshot();
  }

  /** Each tool answers with the page as it looks afterwards, so the model need not ask for it. */
  synchronized List<ToolCallback> formTools() {
    return formTools;
  }

  private String snapshot() {
    return call("browser_snapshot", Map.of());
  }

  private synchronized String call(String tool, Map<String, Object> arguments) {
    var result = client.callTool(new CallToolRequest(tool, arguments));
    String text = result.content().stream()
      .filter(TextContent.class::isInstance)
      .map(c -> ((TextContent) c).text())
      .collect(Collectors.joining("\n"));
    if (Boolean.TRUE.equals(result.isError())) throw new IllegalStateException(tool + ": " + text);
    return text;
  }

  private void start() {
    var server = ServerParameters.builder(command.getFirst())
      .args(command.subList(1, command.size()))
      .arg("--headless")
      .arg("--isolated")
      .arg("--allowed-origins")
      .arg(origin)
      .build();
    var transport = new StdioClientTransport(server, McpJsonDefaults.getMapper());
    transport.setStdErrorHandler(line -> log.debug("browser: {}", line));
    client = McpClient.sync(transport)
      .requestTimeout(Duration.ofSeconds(30))
      .initializationTimeout(Duration.ofSeconds(30))
      .build();
    client.initialize();
    formTools = Arrays.stream(
      SyncMcpToolCallbackProvider.builder()
        .mcpClients(client)
        .toolFilter((connection, tool) -> FORM_TOOLS.contains(tool.name()))
        .toolNamePrefixGenerator((connection, tool) -> tool.name())
        .build()
        .getToolCallbacks()
    )
      .map(tool -> (ToolCallback) new ThenSnapshot(tool))
      .toList();
  }

  /** Ends the browser; the next lookup starts a clean one. */
  @PreDestroy
  synchronized void close() {
    if (client != null) client.close();
    client = null;
  }

  private final class ThenSnapshot implements ToolCallback {

    private final ToolCallback action;

    ThenSnapshot(ToolCallback action) {
      this.action = action;
    }

    @Override
    public ToolDefinition getToolDefinition() {
      return action.getToolDefinition();
    }

    @Override
    public String call(String input) {
      action.call(input);
      return snapshot();
    }
  }
}
