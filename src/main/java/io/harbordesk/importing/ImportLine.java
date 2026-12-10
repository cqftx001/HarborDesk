package io.harbordesk.importing;

/** Progress of one row in an import batch. result is PENDING until the lookup finishes. */
public record ImportLine(String shipmentId, String result, String detail) {}
