package io.harbordesk.notice;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ wiring, only when desk.mq=true. A sent notice publishes to the delay queue; when its
 * TTL expires the message dead-letters to the due queue and the follow-up check runs.
 */
@Configuration
@ConditionalOnProperty(name = "desk.mq", havingValue = "true")
public class NoticeQueueConfig {

  private final NoticeDispatcher dispatcher;

  public NoticeQueueConfig(NoticeDispatcher dispatcher) {
    this.dispatcher = dispatcher;
  }

  @Bean
  public Declarables noticeQueues() {
    DirectExchange exchange = new DirectExchange(NoticeDispatcher.DEAD_LETTER_EXCHANGE);
    Queue due = QueueBuilder.durable(NoticeDispatcher.DUE_QUEUE).build();
    Queue delay = QueueBuilder.durable(dispatcher.delayQueue())
      .ttl(Math.toIntExact(dispatcher.followUpDelay().toMillis()))
      .deadLetterExchange(NoticeDispatcher.DEAD_LETTER_EXCHANGE)
      .deadLetterRoutingKey("due")
      .build();
    return new Declarables(
      exchange,
      due,
      delay,
      QueueBuilder.durable(NoticeDispatcher.SEND_QUEUE).build(),
      BindingBuilder.bind(due).to(exchange).with("due")
    );
  }

  @RabbitListener(queues = NoticeDispatcher.SEND_QUEUE)
  public void onSend(String noticeId) {
    dispatcher.deliver(noticeId);
  }

  @RabbitListener(queues = NoticeDispatcher.DUE_QUEUE)
  public void onDue(String noticeId) {
    dispatcher.markOverdue(noticeId);
  }
}
