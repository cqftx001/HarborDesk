package io.harbordesk.notice;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * One container inside one notice. Terminal, ETA and receipt date are copied from the shipment
 * at send time, so later changes never rewrite what the customer was asked.
 *
 * <p>delivery and sentAt come from the notice and are filled only in the shipment history view.
 */
public record Confirmation(
  String id,
  String noticeId,
  String shipmentId,
  int revision,
  String terminal,
  LocalDate eta,
  LocalDate receiptDate,
  ConfirmationState state,
  String evidence,
  DeliveryStatus delivery,
  OffsetDateTime sentAt
) {}
