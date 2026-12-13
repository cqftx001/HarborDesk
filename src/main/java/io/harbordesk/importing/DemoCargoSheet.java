package io.harbordesk.importing;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Stands in for the Google Sheet when none is configured. Kept in memory, refilled by SheetSync. */
class DemoCargoSheet implements CargoSheet {

  private final List<SheetLine> lines = new ArrayList<>();

  DemoCargoSheet() {
    add(1, "W182");
    add(2, "W182");
    add(3, "Y309");
    add(4, "T718");
    add(5, "W182"); // not on the terminal's page
  }

  private void add(int n, String terminal) {
    var row = new SheetRow(
      "DEMO-00" + n,
      "DEMO000000" + n,
      "Pacific Imports",
      "ops@example.invalid",
      terminal,
      null
    );
    lines.add(new SheetLine(row, null, null));
  }

  @Override
  public synchronized List<SheetLine> read() {
    return List.copyOf(lines);
  }

  @Override
  public synchronized void write(String shipmentId, LocalDate eta, String status) {
    for (int i = 0; i < lines.size(); i++) {
      SheetLine line = lines.get(i);
      SheetRow r = line.row();
      if (!r.id().equals(shipmentId)) continue;
      var row = new SheetRow(
        r.id(),
        r.container(),
        r.customer(),
        r.recipient(),
        r.terminal(),
        eta == null ? r.eta() : eta,
        r.owner()
      );
      lines.set(i, new SheetLine(row, line.alias(), status == null ? line.status() : status));
      return;
    }
    throw badRequest("表格里没有这一行：" + shipmentId);
  }

  @Override
  public boolean connected() {
    return false;
  }
}
