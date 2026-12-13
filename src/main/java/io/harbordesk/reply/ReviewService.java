package io.harbordesk.reply;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.notice.ConfirmationMapper;
import io.harbordesk.notice.ConfirmationState;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskMapper;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The operator's side of reply reading: what the model read is shown per container, and only an
 * operator's click turns it into a confirmation or a new notice with the customer's date.
 */
@Service
public class ReviewService {

  private final SuggestionMapper suggestions;
  private final ConfirmationMapper confirmations;
  private final NoticeService notices;
  private final TaskMapper tasks;
  private final ShipmentMapper shipments;

  public ReviewService(
    SuggestionMapper suggestions,
    ConfirmationMapper confirmations,
    NoticeService notices,
    TaskMapper tasks,
    ShipmentMapper shipments
  ) {
    this.suggestions = suggestions;
    this.confirmations = confirmations;
    this.notices = notices;
    this.tasks = tasks;
    this.shipments = shipments;
  }

  public List<SuggestionMapper.ReviewRow> open(String owner) {
    return suggestions.findOpen(owner);
  }

  /**
   * Accepts a suggestion. A proposed date queues a new notice for that date (the old plan is
   * superseded and the customer confirms again); a confirmation the model could not tie to the
   * container is confirmed with the quoted sentence as evidence. Returns what was done.
   */
  @Transactional
  public String accept(String suggestionId) {
    var row = suggestions.findOpenForUpdate(suggestionId).orElseThrow(ApiErrors::notFound);
    // A new notice changes the shipment, so lock it before the confirmation, as ETA changes do.
    if (row.proposedDate() != null) shipments.findByIdForUpdate(row.shipmentId());
    var current = confirmations
      .findByIdForUpdate(row.confirmationId())
      .orElseThrow(ApiErrors::notFound);
    // The list only shows pending containers, so a refused row disappears on the next refresh.
    if (current.state() != ConfirmationState.PENDING) throw badRequest("该柜安排已变化，请刷新");
    String done;
    if (row.proposedDate() != null) {
      notices.createNotice(List.of(row.shipmentId()), row.proposedDate());
      done = "已按 " + row.proposedDate() + " 生成新通知";
    } else if ("CONFIRMED".equals(row.verdict()) && !row.quote().isBlank()) {
      notices.confirm(row.confirmationId(), "OP 核对后采纳：" + row.quote());
      done = "已确认";
    } else {
      throw badRequest("这条建议没有可直接采纳的结论，请打开详情人工处理");
    }
    suggestions.close(row.id(), "ACCEPTED");
    return done;
  }

  /** Dismisses a suggestion; the review task closes once nothing else is open for the container. */
  @Transactional
  public void dismiss(String suggestionId) {
    var row = suggestions.findOpenForUpdate(suggestionId).orElseThrow(ApiErrors::notFound);
    suggestions.close(row.id(), "DISMISSED");
    if (suggestions.countOpen(row.confirmationId()) == 0) tasks.closeKind(row.confirmationId(), TaskKind.REVIEW);
  }
}
