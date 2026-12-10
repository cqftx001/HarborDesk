package io.harbordesk.task;

public record OwnerBacklog(String ownerName, int pending, int overdue) {}
