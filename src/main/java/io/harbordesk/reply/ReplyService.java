package io.harbordesk.reply;

import static io.harbordesk.common.web.ApiErrors.badRequest;
import static io.harbordesk.common.web.ApiErrors.hasText;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.notice.Confirmation;
import io.harbordesk.notice.ConfirmationRepository;
import io.harbordesk.notice.ConfirmationState;
import io.harbordesk.notice.DeliveryStatus;
import io.harbordesk.notice.Notice;
import io.harbordesk.notice.NoticeItem;
import io.harbordesk.notice.NoticeRepository;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

  private final NoticeRepository notices;
  private final ConfirmationRepository confirmations;
  private final ReplyRepository replies;
  private final TaskRepository tasks;
  private final NoticeService noticeService;
  private final ReplyClassifier classifier;
  private final TransactionTemplate tx;
  private final ObjectMapper json;

  public ReplyService(
    NoticeRepository notices,
    ConfirmationRepository confirmations,
    ReplyRepository replies,
    TaskRepository tasks,
    NoticeService noticeService,
    ReplyClassifier classifier,
    TransactionTemplate tx,
    ObjectMapper json
  ) {
    this.notices = notices;
    this.confirmations = confirmations;
    this.replies = replies;
    this.tasks = tasks;
    this.noticeService = noticeService;
    this.classifier = classifier;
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

    return tx.execute(status -> {
      // Serialize replies to the same notice, then re-check for a concurrent duplicate.
      notices.findByIdForUpdate(noticeId);
      Optional<List<ReplyDecision>> concurrent = alreadyProcessed(reply, noticeId);
      if (concurrent.isPresent()) return concurrent.get();
      List<ReplyDecision> applied = new ArrayList<>();
      for (NoticeItem item : items) {
        applied.add(applyToItem(item, suggestions, reply));
      }
      replies.insert(reply.messageId(), noticeId, reply.text(), toJson(applied));
      return applied;
    });
  }

  private ReplyDecision applyToItem(
    NoticeItem item,
    List<ReplyDecision> suggestions,
    IncomingReply reply
  ) {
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
    boolean trustworthy =
      d != null &&
      d.quote() != null &&
      !d.quote().isBlank() &&
      reply.text().contains(d.quote()) &&
      ACCEPTED_VERDICTS.contains(String.valueOf(d.verdict()));
    if (!trustworthy) {
      tasks.createIfAbsent(id, TaskKind.REVIEW, "请核对客户回信：" + reply.messageId());
      return new ReplyDecision(id, "REVIEW", "");
    }
    if ("CONFIRMED".equals(d.verdict())) noticeService.confirm(id, d.quote());
    return d;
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
