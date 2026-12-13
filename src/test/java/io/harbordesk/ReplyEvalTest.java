package io.harbordesk;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.reply.IncomingReply;
import io.harbordesk.reply.ReplyDecision;
import io.harbordesk.reply.ReplyService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One measurement pass of reply recognition over src/test/resources/eval/replies.tsv, through
 * the real ReplyService (classifier + evidence and state checks). Not part of the normal suite.
 *
 * <p>Run: mvn test -Dtest=ReplyEvalTest -Deval=true -Deval.ai=true|false (AI_* env vars for the model)
 */
@EnabledIfSystemProperty(named = "eval", matches = "true")
@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:eval;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.ai=${eval.ai:true}",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class ReplyEvalTest {

  @Autowired ShipmentService shipments;
  @Autowired NoticeService notices;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired ReplyService replies;
  @Autowired JdbcTemplate db;

  final LocalDate eta = LocalDate.of(2027, 1, 5);
  final LocalDate receipt = LocalDate.of(2027, 1, 7);
  final String email = "buyer@example.invalid";

  @Test
  void evaluate() throws Exception {
    String mode = Boolean.getBoolean("eval.ai") ? "ai" : "rules";
    List<String> lines = Files.readAllLines(
      Path.of("src/test/resources/eval/replies.tsv"), StandardCharsets.UTF_8);
    List<String> out = new ArrayList<>();
    out.add("case\tcontainer\tgold\tpredicted\tgoldDate\tproposedDate\tquote");
    Map<String, Integer> confusion = new TreeMap<>();
    int dateGold = 0, dateRight = 0, dateWrong = 0;
    int total = 0, correct = 0, wrongWrite = 0, goldNotConfirmed = 0, replyExact = 0, cases = 0, errors = 0;
    long millis = 0;
    for (String line : lines) {
      if (line.isBlank() || line.startsWith("#")) continue;
      String[] f = line.split("\t", 5);
      int n = Integer.parseInt(f[1]);
      String[] gold = f[2].split(",");
      String[] goldDate = f[3].split(",");
      List<String> containers = new ArrayList<>();
      List<String> ids = new ArrayList<>();
      for (int i = 0; i < n; i++) {
        String id = Ids.newId();
        String container = "HDKU" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        shipments.create(
          List.of(new NewShipment(id, container, "Demo Buyer", email, "W182", eta, LookupState.FOUND)),
          "operator");
        containers.add(container);
        ids.add(id);
      }
      String notice = notices.createNotice(ids, receipt);
      dispatcher.deliver(notice);
      String text = f[4].replace("\\n", "\n")
        .replace("{X1}", "HDKU" + (Integer.parseInt(containers.get(0).substring(4)) ^ 7));
      for (int i = 0; i < n; i++) text = text.replace("{C" + (i + 1) + "}", containers.get(i));

      cases++;
      long t0 = System.nanoTime();
      List<ReplyDecision> result;
      try {
        result = replies.apply(notice, new IncomingReply(Ids.newId(), email, text));
      } catch (Exception e) {
        errors++;
        result = List.of();
      }
      millis += (System.nanoTime() - t0) / 1_000_000;

      boolean allRight = true;
      for (int i = 0; i < n; i++) {
        String cid = db.queryForObject(
          "select c.id from confirmation c join shipment s on s.id=c.shipment_id where c.notice_id=? and s.container=?",
          String.class, notice, containers.get(i));
        String stored = db.queryForObject("select state from confirmation where id=?", String.class, cid);
        String predicted = result.stream().filter(d -> cid.equals(d.confirmationId()))
          .map(ReplyDecision::verdict).findFirst().orElse("ERROR");
        // What was actually written: CONFIRMED in the table wins over the returned label.
        if ("CONFIRMED".equals(stored)) predicted = "CONFIRMED";
        String quote = result.stream().filter(d -> cid.equals(d.confirmationId()))
          .map(ReplyDecision::quote).findFirst().orElse("");
        String date = result.stream().filter(d -> cid.equals(d.confirmationId()))
          .map(d -> d.proposedDate() == null ? "-" : d.proposedDate().toString()).findFirst().orElse("-");
        List<String> okDates = List.of(goldDate[i].split("\\|"));
        if (!goldDate[i].equals("-")) { dateGold++; if (okDates.contains(date)) dateRight++; }
        if (!date.equals("-") && !okDates.contains(date)) dateWrong++;
        total++;
        if (gold[i].equals(predicted)) correct++; else allRight = false;
        if (!gold[i].equals("CONFIRMED")) {
          goldNotConfirmed++;
          if ("CONFIRMED".equals(predicted)) wrongWrite++;
        }
        confusion.merge(gold[i] + "->" + predicted, 1, Integer::sum);
        out.add(f[0] + "\t" + (i + 1) + "\t" + gold[i] + "\t" + predicted + "\t" + goldDate[i] + "\t" + date + "\t" + quote.replace("\t", " ").replace("\n", " "));
      }
      if (allRight) replyExact++;
    }
    String summary = String.format(
      "EVAL mode=%s replies=%d containers=%d containerAccuracy=%d/%d (%.1f%%) replyExact=%d/%d wrongConfirmWrites=%d/%d goldNotConfirmed (%.1f%%) callErrors=%d avgMsPerReply=%d proposedDateRight=%d/%d wrongProposedDates=%d confusion=%s",
      mode, cases, total, correct, total, 100.0 * correct / total, replyExact, cases,
      wrongWrite, goldNotConfirmed, 100.0 * wrongWrite / goldNotConfirmed, errors, millis / cases,
      dateRight, dateGold, dateWrong, confusion);
    out.add("# " + summary);
    Files.createDirectories(Path.of("target"));
    Files.write(Path.of("target/reply-eval-" + mode + ".tsv"), out, StandardCharsets.UTF_8);
    System.out.println(summary);
  }
}
