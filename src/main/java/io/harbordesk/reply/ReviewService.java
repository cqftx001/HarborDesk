package io.harbordesk.reply;

import static io.harbordesk.common.web.ApiErrors.badRequest;

import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.notice.ConfirmationRepository;
import io.harbordesk.notice.ConfirmationState;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskRepository;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The operator's side of reply reading: what the model read is shown per container, and only an
 * operator's click turns it into a confirmation or a new notice with the customer's date.
 */
@Service
public class ReviewService {

  private final SuggestionRepository suggestions;
  private final ConfirmationRepository confirmations;
  private final NoticeService notices;
  private final TaskRepository tasks;
  private final JdbcTemplate db;

  public ReviewService(
    SuggestionRepository suggestions,
    ConfirmationRepository confirmations,
    NoticeService notices,
    TaskRepository tasks,
    JdbcTemplate db
  ) {
    this.suggestions = suggestions;
    this.confirmations = confirmations;
    this.notices = notices;
    this.tasks = tasks;
    this.db = db;
  }

  public List<SuggestionRepository.ReviewRow> open(String owner) {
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
    var current = confirmations
      .findByIdForUpdate(row.confirmationId())
      .orElseThrow(ApiErrors::notFound);
    if (current.state() != ConfirmationState.PENDING) {
      suggestions.close(row.id(), "STALE");
      throw badRequest("该柜安排已变化，请刷新");
    }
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
    Integer others = db.queryForObject(
      "select count(*) from reply_suggestion where confirmation_id=? and status='OPEN'",
      Integer.class,
      row.confirmationId()
    );
    if (others == null || others == 0) tasks.closeKind(row.confirmationId(), TaskKind.REVIEW);
  }
}
