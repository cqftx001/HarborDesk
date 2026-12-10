package io.harbordesk.shipment;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * One container on one trip. The id comes from the operator's sheet and stays stable, so
 * importing the same row again finds the same shipment.
 *
 * @param revision bumped on every plan or ETA change, used for optimistic checks
 * @param changeNote set when the plan must be sent again (for example ETA moved past receipt)
 */
public record Shipment(
  String id,
  String container,
  String customer,
  String recipient,
  String terminal,
  LocalDate eta,
  LookupState lookupState,
  LocalDate receiptDate,
  int revision,
  String changeNote,
  String ownerName,
  String createdBy,
  OffsetDateTime createdAt
) {}
