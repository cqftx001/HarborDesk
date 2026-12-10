package io.harbordesk.reply;

/** A customer email the operator pasted in, identified by its Message-ID header. */
public record IncomingReply(String messageId, String sender, String text) {}
