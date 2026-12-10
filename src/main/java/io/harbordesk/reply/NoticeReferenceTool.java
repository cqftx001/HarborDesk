package io.harbordesk.reply;

import io.harbordesk.notice.NoticeItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.ai.tool.annotation.Tool;

/**
 * The only tool the model may call. It is created per reply, answers once, and only returns
 * sheet rows that match a container already in the operator's selected notice.
 */
class NoticeReferenceTool {

  private final SheetReferenceClient sheet;
  private final List<NoticeItem> items;
  private boolean used;

  NoticeReferenceTool(SheetReferenceClient sheet, List<NoticeItem> items) {
    this.sheet = sheet;
    this.items = items;
  }

  boolean used() {
    return used;
  }

  @Tool(
    description = "Look up customer aliases and current terminal for this notice's containers when the reply uses an unknown reference. Current sheet data may differ from original notice."
  )
  public List<Map<String, String>> lookupNoticeReferences() throws Exception {
    if (used) return List.of();
    used = true;
    List<Map<String, String>> matches = new ArrayList<>();
    for (var row : sheet.readCargoRows()) {
      for (NoticeItem item : items) {
        if (
          row.path(0).asText().equals(item.shipmentId()) &&
          row.path(1).asText().equals(item.container()) &&
          row.path(2).asText().equals(item.customer())
        ) matches.add(
          Map.of(
            "container",
            item.container(),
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
