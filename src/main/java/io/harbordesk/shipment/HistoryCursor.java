package io.harbordesk.shipment;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;

/**
 * Position of the last row a client has seen. The id breaks ties between rows created at the same
 * moment, so a page never repeats or skips one. Clients pass it back unread.
 */
record HistoryCursor(OffsetDateTime createdAt, String id) {
  static HistoryCursor after(ShipmentSummary last) {
    return new HistoryCursor(last.createdAt(), last.id());
  }

  String encode() {
    return Base64.getUrlEncoder()
      .withoutPadding()
      .encodeToString((createdAt + "|" + id).getBytes(StandardCharsets.UTF_8));
  }

  static HistoryCursor decode(String text) {
    try {
      String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8)
        .split("\\|", 2);
      return new HistoryCursor(OffsetDateTime.parse(parts[0]), parts[1]);
    } catch (RuntimeException e) {
      throw badRequest("翻页位置无效，请重新查询");
    }
  }
}
