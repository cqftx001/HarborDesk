package io.harbordesk.shipment;

import io.harbordesk.notice.ConfirmationState;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/** A ledger row: the shipment and the state of its current (not superseded) confirmation. */
public record ShipmentSummary(
  String id,
  String container,
  String customer,
  String terminal,
  LocalDate eta,
  LookupState lookupState,
  String changeNote,
  String ownerName,
  ConfirmationState confirmationState,
  String confirmationId,
  ShipmentStatus status,
  OffsetDateTime createdAt
) {}
