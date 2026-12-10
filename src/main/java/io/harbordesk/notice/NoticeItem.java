package io.harbordesk.notice;

import java.time.LocalDate;

/** A container asked about in a notice, as reply matching needs it. */
public record NoticeItem(
  String confirmationId,
  String shipmentId,
  String container,
  String customer,
  String terminal,
  LocalDate receiptDate
) {}
