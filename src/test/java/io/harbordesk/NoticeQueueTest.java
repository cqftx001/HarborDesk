package io.harbordesk;

import static org.assertj.core.api.Assertions.assertThat;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentService;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Queue behaviour against a real broker:
 * docker compose up -d rabbit &amp;&amp; mvn test -Dtest=NoticeQueueTest -Dmq=true
 */
@EnabledIfSystemProperty(named = "mq", matches = "true")
@DirtiesContext
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:mq-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.rabbitmq.addresses=amqp://harbor:harbor-local@127.0.0.1:15686",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.followup=PT2S",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=true",
  }
)
class NoticeQueueTest {

  @Autowired ShipmentService shipments;
  @Autowired NoticeService notices;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired RabbitTemplate rabbit;
  @Autowired AmqpAdmin admin;
  @Autowired RabbitListenerEndpointRegistry listeners;
  @Autowired JdbcTemplate db;

  @BeforeEach
  @AfterEach
  void clean() {
    if (!listeners.isRunning()) listeners.start();
    admin.purgeQueue(NoticeDispatcher.SEND_QUEUE, false);
    admin.purgeQueue(NoticeDispatcher.DUE_QUEUE, false);
  }

  @Test
  void aNoticeIsSentAndFollowedUpThroughTheQueues() {
    String n = newNotice();
    waitUntil(() -> "SENT".equals(delivery(n)));
    waitUntil(() -> openOverdue(n) == 1); // delay queue, then due queue
  }

  @Test
  void aSlowConsumerDoesNotMultiplyMessages() {
    listeners.stop();
    var ids = new ArrayList<String>();
    for (int i = 0; i < 50; i++) ids.add(newNotice());
    waitUntil(() -> depth(NoticeDispatcher.SEND_QUEUE) == 50);
    sleep(500);
    age("created_at", 60);
    for (int i = 0; i < 12; i++) dispatcher.scan(); // two minutes of scans at the default 10 s
    sleep(1000);
    long queued = depth(NoticeDispatcher.SEND_QUEUE);
    System.out.println("BACKLOG notices=50 scans=12 messagesInQueue=" + queued);
    listeners.start();
    waitUntil(() -> ids.stream().allMatch(id -> "SENT".equals(delivery(id))));
    assertThat(queued).isEqualTo(50);
  }

  @Test
  void aFailingMessageIsRetriedThenKept() {
    admin.purgeQueue("harbordesk.v2.failed", false);
    long start = System.nanoTime();
    rabbit.convertAndSend("", NoticeDispatcher.SEND_QUEUE, "no-such-notice");
    waitUntil(() -> depth("harbordesk.v2.failed") == 1);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofSeconds(3)); // waits of 1 s and 2 s
    var message = rabbit.receive("harbordesk.v2.failed", 1000);
    assertThat(new String(message.getBody())).isEqualTo("no-such-notice");
    assertThat(message.getMessageProperties().getXDeathHeader().getFirst().get("queue"))
      .isEqualTo(NoticeDispatcher.SEND_QUEUE);
  }

  @Test
  void onlyAConfirmedAndRoutedMessageCountsAsPublished() {
    listeners.stop();
    String routed = newNotice();
    waitUntil(() -> published(routed));

    admin.deleteQueue(NoticeDispatcher.SEND_QUEUE);
    String lost = newNotice();
    sleep(1000);
    assertThat(published(lost)).isFalse(); // the broker confirmed it but had nowhere to put it
    admin.initialize();
    age("created_at", 60);
    dispatcher.scan();
    waitUntil(() -> published(lost));
    assertThat(depth(NoticeDispatcher.SEND_QUEUE)).isEqualTo(1); // only the lost one

    age("published_at", 600); // the routed one went down with the queue; five minutes later it returns
    dispatcher.scan();
    listeners.start();
    waitUntil(() -> "SENT".equals(delivery(lost)) && "SENT".equals(delivery(routed)));
  }

  private String newNotice() {
    String id = Ids.newId();
    LocalDate eta = LocalDate.of(2027, 1, 5);
    shipments.create(
      List.of(new NewShipment(id, "Q" + id.substring(0, 8), "Acme", "a@example.invalid", "W182", eta, LookupState.FOUND)),
      "operator"
    );
    return notices.createNotice(List.of(id), eta.plusDays(2));
  }

  private String delivery(String id) {
    return db.queryForObject("select delivery from notice where id=?", String.class, id);
  }

  private boolean published(String id) {
    return db.queryForObject("select count(*) from notice where id=? and published_at is not null", Integer.class, id) == 1;
  }

  private int openOverdue(String notice) {
    return db.queryForObject(
      "select count(*) from task t join confirmation c on c.id=t.confirmation_id where c.notice_id=? and t.kind='OVERDUE' and t.is_open",
      Integer.class, notice);
  }

  private void age(String column, int seconds) {
    db.update("update notice set " + column + "=" + column + " - interval '" + seconds + "' second where delivery='QUEUED'");
  }

  private long depth(String queue) {
    return admin.getQueueInfo(queue).getMessageCount();
  }

  private static void waitUntil(BooleanSupplier done) {
    for (int i = 0; i < 200 && !done.getAsBoolean(); i++) sleep(100);
    assertThat(done.getAsBoolean()).isTrue();
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      throw new IllegalStateException(e);
    }
  }
}
