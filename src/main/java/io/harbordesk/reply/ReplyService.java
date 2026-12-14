package io.harbordesk.reply;

import static io.harbordesk.common.web.ApiErrors.badRequest;
import static io.harbordesk.common.web.ApiErrors.hasText;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.notice.Confirmation;
import io.harbordesk.notice.ConfirmationMapper;
import io.harbordesk.notice.ConfirmationState;
import io.harbordesk.notice.DeliveryStatus;
import io.harbordesk.notice.Notice;
import io.harbordesk.notice.NoticeItem;
import io.harbordesk.notice.NoticeMapper;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskMapper;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies a customer reply to each container of the notice it answers.
 *
 * <p>Idempotent on Message-ID: the same reply imported twice returns the stored result, and the
 * same id with different text is rejected. The model runs outside the transaction; the result
 * is re-checked under row locks before anything is saved.
 */
@Service
public class ReplyService {

  private static final Set<String> ACCEPTED_VERDICTS = Set.of("CONFIRMED", "PENDING");

  /**
   * Text that addresses the system instead of the shipment. A plain keyword screen, not a full
   * defence: a match only sends the whole reply to a person.
   */
  private static final Pattern INSTRUCTION_LIKE = Pattern.compile(
    "(?i)(ignore\\s+(all\\s+|the\\s+)?(previous|above|prior)\\s+instructions|忽略.{0,8}(指令|指示|提示)" +
    "|^\\s*(system|assistant|developer)\\s*[:：]|\\bmark\\b.{0,80}\\bas\\s+confirmed|标记为已确认|operator approved)",
    Pattern.MULTILINE
  );

  /** Words that speak for containers without naming them, such as "the others". */
  private static final Pattern GROUP_WORDS = Pattern.compile(
    "(?i)其他|其它|其余|剩下|全部|所有|都|均|一起|\\b(all|both|every|each|others?|rest|remaining)\\b"
  );

  private final NoticeMapper notices;
  private final ConfirmationMapper confirmations;
  private final ReplyMapper replies;
  private final TaskMapper tasks;
  private final NoticeService noticeService;
  private final ReplyClassifier classifier;
  private final SuggestionMapper suggestionsForReview;
  private final TransactionTemplate tx;
  private final ObjectMapper json;

  public ReplyService(
    NoticeMapper notices,
    ConfirmationMapper confirmations,
    ReplyMapper replies,
    TaskMapper tasks,
    NoticeService noticeService,
    ReplyClassifier classifier,
    SuggestionMapper suggestionsForReview,
    TransactionTemplate tx,
    ObjectMapper json
  ) {
    this.notices = notices;
    this.confirmations = confirmations;
    this.replies = replies;
    this.tasks = tasks;
    this.noticeService = noticeService;
    this.classifier = classifier;
    this.suggestionsForReview = suggestionsForReview;
    this.tx = tx;
    this.json = json;
  }

  public List<ReplyDecision> apply(String noticeId, IncomingReply reply) {
    if (
      reply == null ||
      !hasText(reply.messageId(), 240) ||
      !hasText(reply.text(), 12000) ||
      !hasText(reply.sender(), 254)
    ) throw badRequest("邮件 ID、发件人及正文必填");
    Notice notice = notices.findById(noticeId).orElseThrow(ApiErrors::notFound);
    if (
      notice.delivery() != DeliveryStatus.SENT ||
      !reply.sender().equalsIgnoreCase(notice.recipient())
    ) throw badRequest("请核对原通知、发送状态和发件人");
    List<NoticeItem> items = confirmations.findItems(noticeId);
    Optional<List<ReplyDecision>> earlier = alreadyProcessed(reply, noticeId);
    if (earlier.isPresent()) return earlier.get();

    List<ReplyDecision> suggestions = classifier.classify(reply.text(), items, notice.body());
    boolean instructionLike = INSTRUCTION_LIKE.matcher(reply.text()).find();

    return tx.execute(status -> {
      // Serialize replies to the same notice, then re-check for a concurrent duplicate.
      notices.findByIdForUpdate(noticeId);
      Optional<List<ReplyDecision>> concurrent = alreadyProcessed(reply, noticeId);
      if (concurrent.isPresent()) return concurrent.get();
      List<ReplyDecision> applied = new ArrayList<>();
      for (NoticeItem item : items) {
        applied.add(applyToItem(item, items, suggestions, reply, instructionLike));
      }
      replies.insert(reply.messageId(), noticeId, reply.text(), toJson(applied));
      return applied;
    });
  }

  private ReplyDecision applyToItem(
    NoticeItem item,
    List<NoticeItem> items,
    List<ReplyDecision> suggestions,
    IncomingReply reply,
    boolean instructionLike
  ) {
    boolean severalContainers = items.size() > 1;
    String id = item.confirmationId();
    Confirmation current = confirmations.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound);
    if (current.state() != ConfirmationState.PENDING) {
      return new ReplyDecision(id, current.state().name(), "");
    }
    List<ReplyDecision> matches = suggestions
      .stream()
      .filter(d -> d != null && id.equals(d.confirmationId()))
      .toList();
    ReplyDecision d = matches.size() == 1 ? matches.getFirst() : null;
    boolean quoted =
      d != null && d.quote() != null && !d.quote().isBlank() && reply.text().contains(d.quote());
    // With several containers in one notice, the evidence must name this container itself.
    boolean namesContainer = !severalContainers || (quoted && d.quote().contains(item.container()));
    boolean trustworthy =
      !instructionLike &&
      quoted &&
      namesContainer &&
      ACCEPTED_VERDICTS.contains(String.valueOf(d.verdict()));
    if (trustworthy) {
      if ("CONFIRMED".equals(d.verdict())) noticeService.confirm(id, d.quote());
      return new ReplyDecision(id, d.verdict(), d.quote());
    }
    if (!instructionLike && !quoted && leftOut(item, items, reply.text())) {
      // Nothing to check: it keeps waiting, and the deadline still raises a follow-up.
      return new ReplyDecision(id, "NOT_MENTIONED", "");
    }
    // A sentence that names another container of this notice but not this one belongs to that
    // container: neither its text nor its date is shown for this one.
    boolean aboutAnother =
      quoted &&
      !d.quote().contains(item.container()) &&
      items.stream().anyMatch(o -> d.quote().contains(o.container()));
    String quote = quoted && !aboutAnother ? d.quote() : "";
    LocalDate proposed = quote.isEmpty()
      ? null
      : checkedDate(d.proposedDate(), quote, item.receiptDate());
    String reason = instructionLike ? "疑似指令注入" : d == null ? null : d.reason();
    tasks.open(id, TaskKind.REVIEW, "请核对客户回信：" + reply.messageId());
    suggestionsForReview.insertOpen(
      id,
      reply.messageId(),
      new ReplyDecision(id, d == null ? null : d.verdict(), quote, proposed, reason)
    );
    return new ReplyDecision(id, "REVIEW", quote, proposed, reason);
  }

  /** The customer answered container by container and said nothing about this one. */
  private static boolean leftOut(NoticeItem item, List<NoticeItem> items, String text) {
    return (
      !text.contains(item.container()) &&
      items.stream().anyMatch(o -> text.contains(o.container())) &&
      !GROUP_WORDS.matcher(text).find()
    );
  }

  /**
   * Keeps a proposed date only if its day of month is written in the evidence sentence and it is a
   * different day within 60 days of the planned one; anything else is dropped, not guessed.
   */
  static LocalDate checkedDate(LocalDate date, String quote, LocalDate planned) {
    if (date == null || date.equals(planned)) return null;
    if (Math.abs(ChronoUnit.DAYS.between(planned, date)) > 60) return null;
    boolean written = Pattern.compile("(?<!\\d)0?" + date.getDayOfMonth() + "(?!\\d)")
      .matcher(quote)
      .find();
    return written ? date : null;
  }

  private Optional<List<ReplyDecision>> alreadyProcessed(IncomingReply reply, String noticeId) {
    return replies
      .findByMessageId(reply.messageId())
      .map(stored -> {
        if (
          !noticeId.equals(stored.noticeId()) || !reply.text().equals(stored.body())
        ) throw badRequest("邮件 ID 已用于其他回信");
        return fromJson(stored.decisionJson());
      });
  }

  private String toJson(List<ReplyDecision> decisions) {
    try {
      return json.writeValueAsString(decisions);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private List<ReplyDecision> fromJson(String text) {
    try {
      return json.readValue(text, new TypeReference<List<ReplyDecision>>() {});
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
