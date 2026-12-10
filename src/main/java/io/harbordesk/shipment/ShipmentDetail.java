package io.harbordesk.shipment;

import io.harbordesk.notice.Confirmation;
import io.harbordesk.reply.ReplyView;
import java.util.List;

public record ShipmentDetail(
  Shipment shipment,
  List<Confirmation> history,
  List<ReplyView> replies,
  List<Handoff> handoffs
) {}
