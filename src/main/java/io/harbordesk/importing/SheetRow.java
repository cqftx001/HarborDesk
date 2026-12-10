package io.harbordesk.importing;

import java.time.LocalDate;

/** One row of the Cargo sheet (columns A:H). owner is optional; empty means the importer. */
public record SheetRow(
  String id,
  String container,
  String customer,
  String recipient,
  String terminal,
  LocalDate eta,
  String owner
) {
  public SheetRow(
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
