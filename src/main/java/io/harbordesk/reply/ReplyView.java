package io.harbordesk.reply;

import java.time.OffsetDateTime;

public record ReplyView(String messageId, String body, OffsetDateTime createdAt) {}
