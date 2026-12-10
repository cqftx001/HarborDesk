package io.harbordesk.notice;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class NoticeController {

  public record CreateNoticeRequest(List<String> shipmentIds, LocalDate receiptDate) {}

  public record DeliveryCheckRequest(boolean accepted) {}

  public record ConfirmRequest(String note) {}

  private final NoticeService noticeService;
  private final NoticeRepository notices;
  private final NoticeDispatcher dispatcher;

  public NoticeController(
    NoticeService noticeService,
    NoticeRepository notices,
    NoticeDispatcher dispatcher
  ) {
    this.noticeService = noticeService;
    this.notices = notices;
    this.dispatcher = dispatcher;
  }

  @PostMapping("/notices")
  public Map<String, String> create(@RequestBody CreateNoticeRequest request) {
    return Map.of(
      "id",
      noticeService.createNotice(request.shipmentIds(), request.receiptDate())
    );
  }

  @GetMapping("/notices")
  public List<Notice> recent() {
    return notices.findRecent();
  }

  @PostMapping("/notices/{id}/delivery-check")
  public void deliveryCheck(
    @PathVariable String id,
    @RequestBody DeliveryCheckRequest request
  ) {
    dispatcher.resolveUncertainDelivery(id, request.accepted());
  }

  @PostMapping("/confirmations/{id}/confirm")
  public void confirm(@PathVariable String id, @RequestBody ConfirmRequest request) {
    noticeService.confirm(id, request.note());
  }
}
