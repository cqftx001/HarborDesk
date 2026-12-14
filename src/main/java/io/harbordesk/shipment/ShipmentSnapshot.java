package io.harbordesk.shipment;

import io.harbordesk.notice.ConfirmationState;
import java.time.LocalDate;

/** Only the current confirmation supplies a receipt date. PENDING is still a proposal. */
public record ShipmentSnapshot(
  String shipmentId,
  String container,
  String customer,
  String terminal,
  LocalDate eta,
  LocalDate receiptDate,
  ConfirmationState confirmationState,
  int revision
) {}
