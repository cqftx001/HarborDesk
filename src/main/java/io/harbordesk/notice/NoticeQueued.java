package io.harbordesk.notice;

/** Published after a notice is saved; sending starts once the transaction commits. */
public record NoticeQueued(String noticeId) {}
