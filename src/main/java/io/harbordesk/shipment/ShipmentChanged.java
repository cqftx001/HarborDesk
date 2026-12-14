package io.harbordesk.shipment;

/** A plan, confirmation or lookup changed inside the current transaction. */
public record ShipmentChanged(String shipmentId) {}
