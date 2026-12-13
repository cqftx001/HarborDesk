package io.harbordesk.importing;

import java.time.LocalDate;
import java.util.List;

/**
 * The table operators keep by hand. They own every column except two: the system writes the ETA and
 * the status, so a cell never has two writers.
 */
public interface CargoSheet {
  List<SheetLine> read();

  /** Writes the two system cells of one shipment. Null leaves a cell as it is. */
  void write(String shipmentId, LocalDate eta, String status);

  /** False for the built-in sample table. */
  boolean connected();
}
