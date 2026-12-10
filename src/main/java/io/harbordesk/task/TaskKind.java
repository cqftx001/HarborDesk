package io.harbordesk.task;

public enum TaskKind {
  /** The customer has not answered before the follow-up deadline. */
  OVERDUE,
  /** A reply could not be matched safely and needs a person to read it. */
  REVIEW,
}
