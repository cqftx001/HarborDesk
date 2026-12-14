package io.harbordesk.notice;

import java.time.OffsetDateTime;

/** One email to one customer that can ask about several containers at once. */
public record Notice(
  String id,
  String customer,
  String recipient,
  String body,
  DeliveryStatus delivery,
  OffsetDateTime createdAt,
  OffsetDateTime sentAt,
  OffsetDateTime dueAt,
  OffsetDateTime sendingSince,
  int sendAttempts,
  String sendError,
  String checkedBy,
  String checkNote,
  OffsetDateTime checkedAt
) {}
