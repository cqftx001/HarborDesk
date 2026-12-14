package io.harbordesk.shipment;

import static io.harbordesk.common.web.ApiErrors.badRequest;
import static io.harbordesk.common.web.ApiErrors.hasText;

import io.harbordesk.auth.service.AccountDirectory;
import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.notice.ConfirmationMapper;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.reply.ReplyMapper;
import io.harbordesk.task.TaskMapper;
import io.harbordesk.common.util.DeskCalendar;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShipmentService {

  private static final int MAX_UNFINISHED = 1000;
  private static final int HISTORY_PAGE = 20;
  private static final String EMAIL = "[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+";

  private final ApplicationEventPublisher events;
  private final ShipmentMapper shipments;
  private final ConfirmationMapper confirmations;
  private final ReplyMapper replies;
  private final TaskMapper tasks;
  private final NoticeService noticeService;
  private final AccountDirectory accounts;

  public ShipmentService(
    ApplicationEventPublisher events,
    ShipmentMapper shipments,
    ConfirmationMapper confirmations,
    ReplyMapper replies,
    TaskMapper tasks,
    NoticeService noticeService,
    AccountDirectory accounts
  ) {
    this.events = events;
    this.shipments = shipments;
    this.confirmations = confirmations;
    this.replies = replies;
    this.tasks = tasks;
    this.noticeService = noticeService;
    this.accounts = accounts;
  }

  /**
   * Creates shipments from sheet rows. A row whose id already exists is skipped, but only if its
   * container, customer, email and terminal still match; otherwise the operator must check it.
   *
   * @return how many new shipments were created
   */
  @Transactional
  public int create(List<NewShipment> rows, String operator) {
    if (rows == null || rows.isEmpty() || rows.size() > 300) throw badRequest(
      "选择 1 至 300 行"
    );
    int inserted = 0;
    for (NewShipment row : rows) {
      validate(row);
      var existing = shipments.findById(row.id());
      if (existing.isPresent()) {
        Shipment s = existing.get();
        if (
          !row.container().equals(s.container()) ||
          !row.customer().equals(s.customer()) ||
          !row.recipient().equals(s.recipient()) ||
          !row.terminal().equals(s.terminal())
        ) throw badRequest("原单柜号、客户、邮箱或码头不匹配，请核对：" + row.id());
        continue;
      }
      inserted += shipments.insert(row, operator);
    }
    return inserted;
  }

  private void validate(NewShipment row) {
    if (
      row == null ||
      !hasText(row.id(), 100) ||
      !hasText(row.customer(), 120) ||
      !hasText(row.container(), 32) ||
      !hasText(row.terminal(), 12) ||
      !hasText(row.recipient(), 254) ||
      !row.recipient().matches(EMAIL) ||
      row.lookupState() == null ||
      (row.lookupState() == LookupState.FOUND) != (row.eta() != null)
    ) throw badRequest("表格字段或查询结果无效");
  }

  /**
   * Saves a new ETA. If it moves past the receipt date already sent to the customer, only this
   * shipment's plan is superseded and flagged; other containers in the same email stay valid.
   */
  @Transactional
  public void updateEta(String id, LocalDate eta, int expectedRevision) {
    if (eta == null) throw badRequest("ETA 必填");
    Shipment s = shipments.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound);
    if (s.revision() != expectedRevision) throw ApiErrors.conflict("记录已变化，请刷新");
    if (eta.equals(s.eta()) && s.lookupState() == LookupState.FOUND) return;
    boolean conflict = s.receiptDate() != null && eta.isAfter(s.receiptDate());
    String note = conflict
      ? "ETA " + eta + " 晚于原收货日 " + s.receiptDate()
      : s.changeNote();
    if (conflict) noticeService.supersedeShipment(id);
    else events.publishEvent(new ShipmentChanged(id));
    shipments.updateEta(id, eta, note);
  }

  /** A new terminal needs its own ETA and a new plan. Never infer a move from a sheet mismatch. */
  @Transactional
  public void updateTerminal(String id, String terminal, LocalDate eta, int expectedRevision) {
    if (!hasText(terminal, 12) || eta == null) throw badRequest("请填写新码头和对应 ETA");
    Shipment s = shipments.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound);
    if (s.revision() != expectedRevision) throw ApiErrors.conflict("记录已变化，请刷新");
    if (s.terminal().equals(terminal.strip())) throw badRequest("码头未变化");
    noticeService.supersedeShipment(id);
    shipments.updateTerminal(id, terminal.strip(), eta);
  }

  @Transactional
  public void updateLookupState(String id, LookupState state, int expectedRevision) {
    if (shipments.updateLookupState(id, state, expectedRevision) == 0) {
      throw ApiErrors.conflict("记录已变化，请刷新");
    }
    events.publishEvent(new ShipmentChanged(id));
  }

  /** Today's work, normally 100 to 200 rows, so it is returned whole and filtered in the browser. */
  public List<ShipmentSummary> unfinished() {
    return shipments.findUnfinished(MAX_UNFINISHED);
  }

  /**
   * Past and present shipments, newest first. Pages continue after the last row seen instead of
   * counting rows to skip, so page 1000 costs the same as page 1.
   */
  public HistoryPage history(
    String container,
    String customer,
    LocalDate from,
    LocalDate to,
    String cursor
  ) {
    if (container != null && container.length() > 32) throw badRequest("柜号过长");
    if (customer != null && customer.length() > 120) throw badRequest("客户名过长");
    if (from != null && to != null && from.isAfter(to)) throw badRequest("开始日期晚于结束日期");
    List<ShipmentSummary> rows = shipments.findHistory(
      blankToNull(container == null ? null : container.toUpperCase(Locale.ROOT)),
      blankToNull(customer),
      from == null ? null : DeskCalendar.startOf(from),
      to == null ? null : DeskCalendar.startOf(to.plusDays(1)),
      cursor == null || cursor.isBlank() ? null : HistoryCursor.decode(cursor),
      HISTORY_PAGE + 1
    );
    if (rows.size() <= HISTORY_PAGE) return new HistoryPage(rows, null);
    List<ShipmentSummary> page = rows.subList(0, HISTORY_PAGE);
    return new HistoryPage(page, HistoryCursor.after(page.getLast()).encode());
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.strip();
  }

  public ShipmentDetail detail(String id) {
    return new ShipmentDetail(
      shipments.findById(id).orElseThrow(ApiErrors::notFound),
      confirmations.findHistory(id),
      replies.findByShipment(id),
      shipments.findHandoffs(id)
    );
  }

  /** Moves a shipment and its open tasks to another operator, keeping a note of why. */
  @Transactional
  public void handoff(String id, String newOwner, String note, String author) {
    if (!hasText(note, 800) || !hasText(newOwner, 64)) throw badRequest(
      "请填写接手人和交接说明"
    );
    accounts.requireActive(newOwner);
    shipments.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound);
    shipments.updateOwner(id, newOwner);
    tasks.reassignOpenTasks(id, newOwner);
    shipments.insertHandoff(id, author, newOwner, note);
  }
}
