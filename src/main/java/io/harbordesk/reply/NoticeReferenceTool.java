package io.harbordesk.reply;

import io.harbordesk.importing.CargoSheet;
import io.harbordesk.importing.SheetLine;
import io.harbordesk.importing.SheetRow;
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

  private final CargoSheet sheet;
  private final List<NoticeItem> items;
  private boolean used;

  NoticeReferenceTool(CargoSheet sheet, List<NoticeItem> items) {
    this.sheet = sheet;
    this.items = items;
  }

  boolean used() {
    return used;
  }

  @Tool(
    description = "Look up customer aliases and current terminal for this notice's containers when the reply uses an unknown reference. Current sheet data may differ from original notice."
  )
  public List<Map<String, String>> lookupNoticeReferences() {
    if (used) return List.of();
    used = true;
    List<Map<String, String>> matches = new ArrayList<>();
    for (SheetLine line : sheet.read()) {
      SheetRow row = line.row();
      for (NoticeItem item : items) {
        if (
          row.id().equals(item.shipmentId()) &&
          row.container().equals(item.container()) &&
          row.customer().equals(item.customer())
        ) matches.add(
          Map.of(
            "container",
            item.container(),
            "terminal",
            row.terminal(),
            "alias",
            line.alias() == null ? "" : line.alias()
          )
        );
      }
    }
    return matches;
  }
}
