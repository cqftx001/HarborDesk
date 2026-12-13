package io.harbordesk.importing;

/** A Cargo row plus the two cells that are not part of an import: customer alias and status. */
public record SheetLine(SheetRow row, String alias, String status) {}
