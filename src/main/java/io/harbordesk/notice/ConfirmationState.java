package io.harbordesk.notice;

/** Customer answer for one container in one notice. SUPERSEDED keeps history after a re-plan. */
public enum ConfirmationState {
  PENDING,
  CONFIRMED,
  SUPERSEDED;

  public static ConfirmationState fromNullable(String value) {
    return value == null ? null : valueOf(value);
  }
}
