package io.harbordesk.shipment;

import java.util.List;

/** One page of history. next is null on the last page. */
public record HistoryPage(List<ShipmentSummary> items, String next) {}
