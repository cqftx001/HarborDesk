package io.harbordesk;

import static org.junit.jupiter.api.Assertions.*;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentService;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.web.server.ResponseStatusException;

/** What happens to a notice when the mail server cannot be reached, or hangs up half way. */
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:delivery-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.mail.host=127.0.0.1",
    "spring.mail.properties.mail.smtp.auth=false",
    "spring.mail.properties.mail.smtp.starttls.required=false",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.ai=false",
    "desk.smtp=true",
    "desk.mq=false",
  }
)
class DeliveryFailureTest {

  @Autowired ShipmentService shipments;
  @Autowired NoticeService notices;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired JavaMailSenderImpl mail;
  @Autowired JdbcTemplate db;

  MailServer server;

  @BeforeEach
  void start() throws IOException {
    db.update("update notice set delivery='CANCELLED'");
    server = new MailServer();
    mail.setPort(server.port());
  }

  @AfterEach
  void stop() throws IOException {
    server.close();
  }

  @Test
  void anUnreachableServerIsTriedAgainAndTheMailGoesOutOnce() throws IOException {
    String n = newNotice();
    server.close();
    dispatcher.scan();
    assertEquals("QUEUED", delivery(n)); // nothing was handed over, so trying again is safe
    dispatcher.scan();
    assertEquals(1, attempts(n)); // not before its waiting time is over

    server = new MailServer();
    mail.setPort(server.port());
    db.update("update notice set retry_at=current_timestamp - interval '1' second where id=?", n);
    dispatcher.scan();
    dispatcher.scan();
    assertEquals("SENT", delivery(n));
    assertEquals(1, server.accepted.get());
  }

  @Test
  void afterFiveFailedConnectionsAPersonDecides() throws IOException {
    String n = newNotice();
    server.close();
    for (int i = 0; i < 7; i++) {
      db.update("update notice set retry_at=null where id=?", n);
      dispatcher.scan();
    }
    assertEquals("VERIFY", delivery(n));
    assertEquals(5, attempts(n));
  }

  /** The server may have kept the mail before the line dropped, so sending again could double it. */
  @Test
  void aLineThatDropsAfterTheMessageIsNeverRetriedByTheProgram() {
    server.dropAfterMessage = true;
    String n = newNotice();
    dispatcher.scan();
    dispatcher.scan();
    assertEquals("VERIFY", delivery(n));
    assertEquals(1, server.accepted.get());

    assertThrows(ResponseStatusException.class, () ->
      dispatcher.resolveUncertainDelivery(n, true, "kevin", " ")
    );
    dispatcher.resolveUncertainDelivery(n, true, "kevin", "已发送文件夹里有这封");
    assertEquals("SENT", delivery(n));
    var row = db.queryForMap("select checked_by,check_note,checked_at,due_at from notice where id=?", n);
    assertEquals("kevin", row.get("checked_by"));
    assertEquals("已发送文件夹里有这封", row.get("check_note"));
    assertNotNull(row.get("checked_at"));
    assertNotNull(row.get("due_at")); // the 24 hours start only now that it is known to be sent
    assertThrows(ResponseStatusException.class, () ->
      dispatcher.resolveUncertainDelivery(n, false, "kevin", "再点一次")
    );
  }

  private String newNotice() {
    String id = Ids.newId();
    LocalDate eta = LocalDate.of(2027, 1, 5);
    shipments.create(
      List.of(new NewShipment(id, "D" + id.substring(0, 8), "Acme", "a@example.invalid", "W182", eta, LookupState.FOUND)),
      "operator"
    );
    return notices.createNotice(List.of(id), eta.plusDays(2));
  }

  private String delivery(String id) {
    return db.queryForObject("select delivery from notice where id=?", String.class, id);
  }

  private int attempts(String id) {
    return db.queryForObject("select send_attempts from notice where id=?", Integer.class, id);
  }

  /** Just enough SMTP to take one message per connection. */
  static class MailServer {

    final AtomicInteger accepted = new AtomicInteger();
    volatile boolean dropAfterMessage;
    private final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());

    MailServer() throws IOException {
      Thread.ofVirtual().start(() -> {
        while (!socket.isClosed()) {
          try (Socket client = socket.accept()) {
            talk(client);
          } catch (IOException e) {
            // Closed by the test, or the client hung up.
          }
        }
      });
    }

    int port() {
      return socket.getLocalPort();
    }

    void close() throws IOException {
      socket.close();
    }

    private void talk(Socket client) throws IOException {
      var in = new BufferedReader(new InputStreamReader(client.getInputStream()));
      say(client, "220 test");
      for (String line; (line = in.readLine()) != null; ) {
        if (line.startsWith("DATA")) {
          say(client, "354 go on");
          while (!".".equals(in.readLine())) continue;
          accepted.incrementAndGet();
          if (dropAfterMessage) return;
        } else if (line.startsWith("QUIT")) {
          say(client, "221 bye");
          return;
        }
        say(client, "250 ok");
      }
    }

    private static void say(Socket client, String line) throws IOException {
      client.getOutputStream().write((line + "\r\n").getBytes());
    }
  }
}
