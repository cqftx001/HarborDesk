package io.harbordesk.reply;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * Outcome for one container. verdict is CONFIRMED, PENDING or REVIEW for a container that was
 * pending; otherwise it repeats the container's existing state. quote is the reply sentence used
 * as evidence, empty when there is none.
 */
public record ReplyDecision(
  @JsonAlias("id") String confirmationId,
  String verdict,
  String quote
) {}
