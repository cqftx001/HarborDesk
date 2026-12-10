package io.harbordesk.notice;

/**
 * QUEUED → SENDING → SENT. VERIFY means the SMTP result is unknown and a person must check the
 * sent folder; CANCELLED means the plan changed before the notice went out.
 */
public enum DeliveryStatus {
  QUEUED,
  SENDING,
  SENT,
  VERIFY,
  CANCELLED,
}
