package io.harbordesk;

import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.*;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Dispatch {

  static final String SEND = "harbordesk.notice.send",
    DUE = "harbordesk.followup.due",
    DLX = "harbordesk.followup";
  final Duration wait;
  final JdbcTemplate db;
  final Operations ops;
  final TransactionTemplate tx;
  final RabbitTemplate rabbit;
  final JavaMailSender mail;
  final boolean mq, smtp;
  final String from;

  Dispatch(
    Operations ops,
    TransactionTemplate tx,
    RabbitTemplate rabbit,
    JavaMailSender mail,
    @Value("${desk.followup}") Duration wait,
    @Value("${desk.mq}") boolean mq,
    @Value("${desk.smtp}") boolean smtp,
    @Value("${MAIL_FROM:desk@example.invalid}") String from
  ) {
    this.ops = ops;
    this.db = ops.jdbc();
    this.tx = tx;
    this.rabbit = rabbit;
    this.mail = mail;
    this.wait = wait;
    this.mq = mq;
    this.smtp = smtp;
    this.from = from;
  }

  String delayQueue() {
    return "harbordesk.followup.delay." + wait.toMillis();
  }

  @TransactionalEventListener
  public void queued(Operations.NoticeQueued n) {
    if (mq) publish(SEND, n.id());
  }

  private void publish(String queue, String id) {
    try {
      rabbit.convertAndSend("", queue, id);
    } catch (RuntimeException e) {
      LoggerFactory.getLogger(getClass()).warn(
        "Queue unavailable; pending task retained: {}",
        id
      );
    }
  }

  @Scheduled(
    fixedDelayString = "${desk.scan-ms:10000}",
    initialDelayString = "${desk.scan-ms:10000}"
  )
  public void recover() {
    db.update(
      "update notice set delivery='VERIFY' where delivery='SENDING' and sending_since<?",
      OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(10)
    );
    for (String id : db.queryForList(
      "select id from notice where delivery='QUEUED' order by created_at limit 100",
      String.class
    )) {
      if (mq) publish(SEND, id);
      else deliver(id);
    }
    for (String id : db.queryForList(
      """
      select distinct n.id from notice n join confirmation c on c.notice_id=n.id
      where n.delivery='SENT' and n.due_at<=current_timestamp and c.state='PENDING'
      and not exists(select 1 from task t where t.kind='OVERDUE' and t.confirmation_id=c.id) limit 100
      """,
      String.class
    ))
      due(id);
  }

  void deliver(String id) {
    var payload = tx.execute(s -> {
      var n = ops.one("select * from notice where id=? for update", id);
      if (!"QUEUED".equals(n.get("delivery"))) return null;
      int stale = db.queryForObject(
        "select count(*) from confirmation where notice_id=? and state='SUPERSEDED'",
        Integer.class,
        id
      );
      // Never send a snapshot already known to be obsolete.
      if (stale > 0) {
        db.update("update notice set delivery='CANCELLED' where id=?", id);
        db.update(
          "update shipment set change_note='请重新生成通知' where id in (select shipment_id from confirmation where notice_id=? and state='PENDING')",
          id
        );
        db.update(
          "update confirmation set state='SUPERSEDED' where notice_id=?",
          id
        );
        return null;
      }
      db.update(
        "update notice set delivery='SENDING',sending_since=current_timestamp where id=?",
        id
      );
      return n;
    });
    if (payload == null) return;
    try {
      if (smtp) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo((String) payload.get("recipient"));
        message.setSubject("Container confirmation [" + id + "]");
        message.setText((String) payload.get("body"));
        mail.send(message);
      }
    } catch (RuntimeException ex) {
      db.update("update notice set delivery='VERIFY' where id=?", id);
      return;
    }
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    db.update(
      "update notice set delivery='SENT',sent_at=?,due_at=? where id=?",
      now,
      now.plus(wait),
      id
    );
    if (mq) publish(delayQueue(), id);
  }

  void reconcile(String id, boolean accepted) {
    tx.executeWithoutResult(s -> {
      var n = ops.one("select delivery from notice where id=? for update", id);
      if (!"VERIFY".equals(n.get("delivery"))) throw Operations.bad(
        "仅可核实发送状态不明的通知"
      );
      if (accepted) {
        // Use the original send attempt as reminder baseline; the periodic scan catches an already due notice.
        var started = ops
          .jdbc()
          .queryForObject(
            "select sending_since from notice where id=?",
            OffsetDateTime.class,
            id
          );
        db.update(
          "update notice set delivery='SENT',sent_at=?,due_at=? where id=?",
          started,
          started.plus(wait),
          id
        );
      } else {
        db.update("update notice set delivery='QUEUED' where id=?", id);
      }
    });
  }

  void due(String notice) {
    tx.executeWithoutResult(s -> {
      var ids = db.queryForList(
        """
        select c.id from confirmation c join notice n on n.id=c.notice_id
        where n.id=? and n.delivery='SENT' and n.due_at<=current_timestamp order by c.id
        """,
        String.class,
        notice
      );
      for (String id : ids)
        if (
          "PENDING".equals(
            ops
              .one("select state from confirmation where id=? for update", id)
              .get("state")
          )
        ) ops.task(id, "OVERDUE", "收货安排仍待客户确认");
    });
  }
}

@Configuration
@ConditionalOnProperty(name = "desk.mq", havingValue = "true")
class QueueConfig {

  @Bean
  Declarables queues(Dispatch d) {
    var exchange = new DirectExchange(Dispatch.DLX);
    var due = QueueBuilder.durable(Dispatch.DUE).build();
    var delay = QueueBuilder.durable(d.delayQueue())
      .ttl(Math.toIntExact(d.wait.toMillis()))
      .deadLetterExchange(Dispatch.DLX)
      .deadLetterRoutingKey("due")
      .build();
    return new Declarables(
      exchange,
      due,
      delay,
      QueueBuilder.durable(Dispatch.SEND).build(),
      BindingBuilder.bind(due).to(exchange).with("due")
    );
  }

  @RabbitListener(queues = Dispatch.SEND)
  void send(String id) {
    dispatch.deliver(id);
  }

  @RabbitListener(queues = Dispatch.DUE)
  void due(String id) {
    dispatch.due(id);
  }

  private final Dispatch dispatch;

  QueueConfig(Dispatch dispatch) {
    this.dispatch = dispatch;
  }
}
