package io.harbordesk.notice;

import static io.harbordesk.common.web.ApiErrors.badRequest;
import static io.harbordesk.common.web.ApiErrors.hasText;

import io.harbordesk.common.util.Ids;
import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.Shipment;
import io.harbordesk.shipment.ShipmentChanged;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.task.TaskMapper;
import java.time.LocalDate;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NoticeService {

  private final NoticeMapper notices;
  private final ConfirmationMapper confirmations;
  private final ShipmentMapper shipments;
  private final TaskMapper tasks;
  private final ApplicationEventPublisher events;

  public NoticeService(
    NoticeMapper notices,
    ConfirmationMapper confirmations,
    ShipmentMapper shipments,
    TaskMapper tasks,
    ApplicationEventPublisher events
  ) {
    this.notices = notices;
    this.confirmations = confirmations;
    this.shipments = shipments;
    this.tasks = tasks;
    this.events = events;
  }

  /**
   * Queues one email asking a customer to confirm a receipt date for several containers. Each
   * container gets its own PENDING confirmation and any older plan for it is superseded.
   */
  @Transactional
  public String createNotice(List<String> shipmentIds, LocalDate receiptDate) {
    if (
      shipmentIds == null ||
      shipmentIds.isEmpty() ||
      shipmentIds.size() > 100 ||
      receiptDate == null
    ) throw badRequest("选择同一客户的货柜和收货日期");
    // Lock in a fixed order so two notices over the same containers cannot deadlock.
    List<Shipment> selected = shipmentIds
      .stream()
      .distinct()
      .sorted()
      .map(id -> shipments.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound))
      .toList();
    String customer = selected.getFirst().customer();
    String recipient = selected.getFirst().recipient();
    StringBuilder body = new StringBuilder(
      "Please confirm receipt on " + receiptDate + " for each container below:\n"
    );
    for (Shipment s : selected) {
      if (
        !customer.equals(s.customer()) || !recipient.equals(s.recipient())
      ) throw badRequest("仅可合并同一客户和收件人");
      if (
        s.lookupState() != LookupState.FOUND || s.eta().isAfter(receiptDate)
      ) throw badRequest("ETA 缺失或晚于收货日期");
      if (
        receiptDate.equals(s.receiptDate()) && s.changeNote() == null
      ) throw badRequest("此安排已有通知；变更安排后才能再次发送");
      body
        .append(s.container())
        .append(" | ")
        .append(s.terminal())
        .append(" | ETA ")
        .append(s.eta())
        .append('\n');
    }
    String noticeId = Ids.newId();
    notices.insertQueued(noticeId, customer, recipient, body.toString());
    for (Shipment s : selected) {
      int revision = s.revision() + 1;
      supersedeShipment(s.id());
      shipments.savePlan(s.id(), revision, receiptDate);
      confirmations.insertPending(
        noticeId,
        s.id(),
        revision,
        s.terminal(),
        s.eta(),
        receiptDate
      );
    }
    events.publishEvent(new NoticeQueued(noticeId));
    return noticeId;
  }

  /**
   * Same, for a background job whose list may be out of date: shipments that got a plan in the
   * meantime are left out.
   */
  @Transactional
  public void createNoticeIfStillNeeded(List<String> shipmentIds, LocalDate receiptDate) {
    List<String> open = shipmentIds
      .stream()
      .sorted()
      .map(id -> shipments.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound))
      .filter(s -> s.receiptDate() == null || s.changeNote() != null)
      .map(Shipment::id)
      .toList();
    if (!open.isEmpty()) createNotice(open, receiptDate);
  }

  /** Marks one container confirmed. Safe to call twice; a superseded plan cannot be confirmed. */
  @Transactional
  public void confirm(String confirmationId, String evidence) {
    Confirmation c = confirmations
      .findByIdForUpdate(confirmationId)
      .orElseThrow(ApiErrors::notFound);
    if (c.state() == ConfirmationState.SUPERSEDED) throw badRequest("旧安排已失效");
    if (!hasText(evidence, 5000)) throw badRequest("请填写确认依据");
    if (c.state() == ConfirmationState.CONFIRMED) return;
    Notice notice = notices.findById(c.noticeId()).orElseThrow(ApiErrors::notFound);
    if (notice.delivery() != DeliveryStatus.SENT) throw badRequest("通知尚未发出");
    confirmations.markConfirmed(confirmationId, evidence);
    tasks.closeForConfirmation(confirmationId);
    events.publishEvent(new ShipmentChanged(c.shipmentId()));
  }

  /** Invalidates every open plan for a shipment and closes its follow-up tasks. */
  @Transactional
  public void supersedeShipment(String shipmentId) {
    confirmations.supersedeForShipment(shipmentId);
    tasks.closeForShipment(shipmentId);
    events.publishEvent(new ShipmentChanged(shipmentId));
  }
}
