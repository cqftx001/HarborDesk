package io.harbordesk.notice;

import io.harbordesk.common.web.ApiErrors;
import io.harbordesk.shipment.ShipmentChanged;
import io.harbordesk.shipment.ShipmentMapper;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskMapper;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.eclipse.angus.mail.util.MailConnectException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends queued notices and raises follow-up tasks when customers do not answer in time.
 *
 * <p>With RabbitMQ on, sending runs from the send queue and the deadline is a TTL message that
 * dead-letters into the due queue. A scheduled scan does the same work from the database, so a
 * lost message only delays the step. With RabbitMQ off the scan is the only path.
 */
@Component
public class NoticeDispatcher {

  // v2: a declared queue cannot change its arguments, so adding dead-lettering needs new names.
  public static final String SEND_QUEUE = "harbordesk.v2.notice.send";
  public static final String DUE_QUEUE = "harbordesk.v2.followup.due";
  public static final String FAILED_QUEUE = "harbordesk.v2.failed";
  public static final String DEAD_LETTER_EXCHANGE = "harbordesk.v2.dead-letter";

  /** Long enough for a confirm to arrive, so the scan does not race the first publish. */
  private static final Duration CONFIRM_GRACE = Duration.ofSeconds(10);
  private static final Duration REPUBLISH_AFTER = Duration.ofMinutes(5);
  /** Waits after the first, second... failed connection: an hour in all before a person decides. */
  private static final List<Duration> RETRY_WAITS = List.of(
    Duration.ofMinutes(1),
    Duration.ofMinutes(5),
    Duration.ofMinutes(15),
    Duration.ofMinutes(40)
  );

  private static final Logger log = LoggerFactory.getLogger(NoticeDispatcher.class);

  private final NoticeMapper notices;
  private final ConfirmationMapper confirmations;
  private final ApplicationEventPublisher events;
  private final ShipmentMapper shipments;
  private final TaskMapper tasks;
  private final TransactionTemplate tx;
  private final RabbitTemplate rabbit;
  private final JavaMailSender mail;
  private final Duration followUpDelay;
  private final boolean mqEnabled;
  private final boolean smtpEnabled;
  private final String from;

  public NoticeDispatcher(
    NoticeMapper notices,
    ConfirmationMapper confirmations,
    ApplicationEventPublisher events,
    ShipmentMapper shipments,
    TaskMapper tasks,
    TransactionTemplate tx,
    RabbitTemplate rabbit,
    JavaMailSender mail,
    @Value("${desk.followup}") Duration followUpDelay,
    @Value("${desk.mq}") boolean mqEnabled,
    @Value("${desk.smtp}") boolean smtpEnabled,
    @Value("${MAIL_FROM:desk@example.invalid}") String from
  ) {
    this.notices = notices;
    this.confirmations = confirmations;
    this.events = events;
    this.shipments = shipments;
    this.tasks = tasks;
    this.tx = tx;
    this.rabbit = rabbit;
    this.mail = mail;
    this.followUpDelay = followUpDelay;
    this.mqEnabled = mqEnabled;
    this.smtpEnabled = smtpEnabled;
    this.from = from;
    if (mqEnabled) rabbit.setConfirmCallback(this::onConfirm);
  }

  public Duration followUpDelay() {
    return followUpDelay;
  }

  /** One delay queue per configured delay, so changing the delay never mixes old TTLs. */
  public String delayQueue() {
    return "harbordesk.v2.followup.delay." + followUpDelay.toMillis();
  }

  @TransactionalEventListener
  public void onNoticeQueued(NoticeQueued event) {
    if (mqEnabled) publish(SEND_QUEUE, event.noticeId());
  }

  /**
   * The notice row is the outbox: it is committed before anything is published, so a lost message
   * can always be published again. The broker confirms asynchronously; see onConfirm.
   */
  private void publish(String queue, String noticeId) {
    try {
      rabbit.convertAndSend("", queue, noticeId, new CorrelationData(queue + "|" + noticeId));
    } catch (RuntimeException e) {
      log.warn("Queue unavailable; the scan will pick up {}", noticeId);
    }
  }

  /** Records that a send message is safely in its queue. Anything else is left to the scan. */
  void onConfirm(CorrelationData data, boolean ack, String cause) {
    if (data == null) return;
    String[] parts = data.getId().split("\\|", 2);
    // An unroutable message is confirmed too, but comes back as returned first.
    if (!ack || data.getReturned() != null) {
      log.warn("Message {} did not reach {}: {}", parts[1], parts[0], cause);
    } else if (SEND_QUEUE.equals(parts[0])) {
      notices.markPublished(parts[1], OffsetDateTime.now(ZoneOffset.UTC));
    }
  }

  @Scheduled(
    fixedDelayString = "${desk.scan-ms:10000}",
    initialDelayString = "${desk.scan-ms:10000}"
  )
  public void scan() {
    notices.moveStuckSendingToVerify(
      OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(10)
    );
    if (mqEnabled) {
      OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
      for (String id : notices.findUnpublishedIds(
        now.minus(CONFIRM_GRACE),
        now.minus(REPUBLISH_AFTER),
        100
      )) publish(SEND_QUEUE, id);
    } else {
      for (String id : notices.findQueuedIds(100)) deliver(id);
    }
    for (String id : notices.findDueWithoutFollowup(100)) markOverdue(id);
  }

  /** Claims a queued notice, sends it, and records the result. */
  public void deliver(String noticeId) {
    Notice notice = tx.execute(status -> claimForSending(noticeId));
    if (notice == null) return;
    try {
      if (smtpEnabled) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(notice.recipient());
        message.setSubject("Container confirmation [" + noticeId + "]");
        message.setText(notice.body());
        mail.send(message);
      }
    } catch (RuntimeException e) {
      onSendFailure(noticeId, notice.sendAttempts() + 1, e);
      return;
    }
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    notices.markSent(noticeId, now, now.plus(followUpDelay));
    if (mqEnabled) publish(delayQueue(), noticeId);
  }

  /**
   * Only a mail that certainly never left is sent again by the program. After anything else the
   * server may already have it, so a person checks before any resend.
   */
  private void onSendFailure(String noticeId, int attempts, RuntimeException e) {
    if (!neverConnected(e)) {
      log.warn("Notice {} may or may not have been sent", noticeId, e);
      notices.askForCheck(noticeId, "发送时出错，结果未知");
    } else if (attempts > RETRY_WAITS.size()) {
      log.warn("Notice {} not sent: no connection after {} attempts", noticeId, attempts);
      notices.askForCheck(noticeId, "连不上邮件服务器，已试 " + attempts + " 次，邮件没有发出");
    } else {
      OffsetDateTime retryAt = OffsetDateTime.now(ZoneOffset.UTC).plus(RETRY_WAITS.get(attempts - 1));
      notices.requeue(noticeId, attempts, retryAt, "连不上邮件服务器，稍后自动重试");
    }
  }

  /** Any other mail error can happen after the server took the message. */
  private static boolean neverConnected(RuntimeException e) {
    return e instanceof MailSendException && e.getCause() instanceof MailConnectException;
  }

  private Notice claimForSending(String noticeId) {
    Notice notice = notices.findByIdForUpdate(noticeId).orElseThrow(ApiErrors::notFound);
    if (notice.delivery() != DeliveryStatus.QUEUED) return null;
    // Never send a text already known to be out of date; the next arrival check writes a new one.
    if (confirmations.countOutdated(noticeId) > 0) {
      notices.updateDelivery(noticeId, DeliveryStatus.CANCELLED);
      shipments.requestNewNotice(noticeId);
      confirmations.supersedeForNotice(noticeId);
      for (NoticeItem item : confirmations.findItems(noticeId)) {
        events.publishEvent(new ShipmentChanged(item.shipmentId()));
      }
      return null;
    }
    notices.markSending(noticeId);
    return notice;
  }

  /** An operator checked the sent folder for a notice in VERIFY; who and why is kept. */
  public void resolveUncertainDelivery(
    String noticeId,
    boolean wasSent,
    String operator,
    String note
  ) {
    if (!ApiErrors.hasText(note, 500)) throw ApiErrors.badRequest("请填写核实依据");
    tx.executeWithoutResult(status -> {
      Notice notice = notices.findByIdForUpdate(noticeId).orElseThrow(ApiErrors::notFound);
      if (notice.delivery() != DeliveryStatus.VERIFY) throw ApiErrors.badRequest(
        "仅可核实发送状态不明的通知"
      );
      notices.recordCheck(noticeId, operator, note);
      if (wasSent) {
        // Count the deadline from the original attempt; the scan catches one already due.
        OffsetDateTime started = notice.sendingSince();
        notices.markSent(noticeId, started, started.plus(followUpDelay));
      } else {
        notices.requeue(noticeId, 0, null, null);
      }
    });
  }

  /**
   * Raises one OVERDUE task for each container still pending after the deadline, except where a
   * reply already waits for a person: one container needs one task.
   */
  public void markOverdue(String noticeId) {
    tx.executeWithoutResult(status -> {
      for (String id : confirmations.findIdsPastDue(noticeId)) {
        // Same row lock as a manual confirmation, so the two cannot interleave.
        Confirmation c = confirmations.findByIdForUpdate(id).orElseThrow(ApiErrors::notFound);
        if (
          c.state() == ConfirmationState.PENDING && !tasks.isOpen(id, TaskKind.REVIEW)
        ) tasks.open(id, TaskKind.OVERDUE, "收货安排仍待客户确认");
      }
    });
  }
}
