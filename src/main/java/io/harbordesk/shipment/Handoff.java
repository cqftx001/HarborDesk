package io.harbordesk.shipment;

import java.time.OffsetDateTime;

public record Handoff(
  String id,
  String shipmentId,
  String author,
  String ownerName,
  String note,
  OffsetDateTime createdAt
) {}
