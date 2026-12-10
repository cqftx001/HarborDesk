package io.harbordesk.reply;

import com.fasterxml.jackson.annotation.JsonAlias;
import java.time.LocalDate;

/**
 * Outcome for one container. verdict is CONFIRMED, PENDING or REVIEW for a container that was
 * pending; otherwise it repeats the container's existing state. quote is the reply sentence used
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
