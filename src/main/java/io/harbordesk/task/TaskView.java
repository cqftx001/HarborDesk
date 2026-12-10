package io.harbordesk.task;

public record TaskView(
  String id,
  String confirmationId,
  TaskKind kind,
  String ownerName,
  String note,
  String shipmentId,
  String container
) {}
