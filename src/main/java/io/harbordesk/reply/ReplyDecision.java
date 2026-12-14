package io.harbordesk.reply;

import com.fasterxml.jackson.annotation.JsonAlias;
import java.time.LocalDate;

/**
 * Outcome for one container. For a container that was pending, verdict is CONFIRMED, PENDING,
 * REVIEW, or NOT_MENTIONED when the customer only wrote about others in the same notice; otherwise it repeats the container's existing state. quote is the reply sentence used
 * as evidence, empty when there is none. proposedDate and reason are what the model read from the
 * reply (a new receipt date the customer asked for, and why); they are only suggestions for an
 * operator and never change a plan by themselves.
 */
public record ReplyDecision(
  @JsonAlias("id") String confirmationId,
  String verdict,
  String quote,
  LocalDate proposedDate,
  String reason
) {
  public ReplyDecision(String confirmationId, String verdict, String quote) {
    this(confirmationId, verdict, quote, null, null);
  }
}
