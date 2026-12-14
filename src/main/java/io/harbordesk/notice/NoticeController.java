package io.harbordesk.notice;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.security.AuthenticatedAccount;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

  /** accepted: the mail is in the sent folder. note: what the operator based that on. */
  public record DeliveryCheckRequest(boolean accepted, String note) {}

  public record ConfirmRequest(String note) {}

  private final NoticeService noticeService;
  private final NoticeMapper notices;
  private final NoticeDispatcher dispatcher;
  private final AccountDirectory accounts;

  public NoticeController(
    NoticeService noticeService,
    NoticeMapper notices,
    NoticeDispatcher dispatcher,
    AccountDirectory accounts
  ) {
    this.noticeService = noticeService;
    this.notices = notices;
    this.dispatcher = dispatcher;
    this.accounts = accounts;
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
    @RequestBody DeliveryCheckRequest request,
    @AuthenticationPrincipal AuthenticatedAccount user
  ) {
    dispatcher.resolveUncertainDelivery(
      id,
      request.accepted(),
      accounts.usernameOf(user.accountId()),
      request.note()
    );
  }

  @PostMapping("/confirmations/{id}/confirm")
  public void confirm(@PathVariable String id, @RequestBody ConfirmRequest request) {
    noticeService.confirm(id, request.note());
  }
}
