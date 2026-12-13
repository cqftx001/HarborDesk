package io.harbordesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

import io.harbordesk.importing.CargoSheet;
import io.harbordesk.importing.PortLookup;
import io.harbordesk.importing.SheetRow;
import io.harbordesk.importing.TrackingResult;
import io.harbordesk.shipment.LookupState;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

/**
 * Real model, real browser, the three demo terminals. Needs Chrome, web/node_modules and AI_* set:
 * mvn test -Dtest=PortLookupEvalTest -Dports=true
 */
@EnabledIfSystemProperty(named = "ports", matches = "true")
@SpringBootTest(
  webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
  properties = {
    "server.port=18196",
    "spring.datasource.url=jdbc:h2:mem:ports;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.sheet-ms=3600000",
    "desk.ai=true",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class PortLookupEvalTest {

  private record Case(String terminal, String container, LookupState state, Integer days) {}

  /** days = arrival, counted from today, as written in static/ports/*.html. */
  private static final List<Case> CASES = List.of(
    found("W182", 1, 1), found("W182", 2, 2), found("W182", 11, 6), found("W182", 12, 6),
    found("W182", 13, 0), found("W182", 14, 3), found("W182", 15, 15), none("W182", 16),
    missing("W182", 5),
    found("Y309", 3, 2), found("Y309", 21, 3), found("Y309", 22, 8), found("Y309", 23, 8),
    found("Y309", 24, 1), found("Y309", 25, 0), found("Y309", 26, 12), none("Y309", 27),
    missing("Y309", 1),
    found("T718", 4, 10), found("T718", 31, 10), found("T718", 32, 1), found("T718", 33, 1),
    found("T718", 34, 3), found("T718", 35, 7), found("T718", 36, 20), none("T718", 37),
    missing("T718", 3)
  );

  @Autowired PortLookup ports;
  @MockBean CargoSheet sheet;

  @Test
  void readsEveryTerminal() {
    List<String> wrong = new ArrayList<>();
    List<Long> times = new ArrayList<>();
    LocalDate today = LocalDate.now();
    for (Case c : CASES) {
      var expected = new TrackingResult(c.state(), c.days() == null ? null : today.plusDays(c.days()));
      Mockito.clearInvocations(sheet);
      long start = System.nanoTime();
      var row = new SheetRow(c.container(), c.container(), "Acme", "ops@example.invalid", c.terminal(), null);
      TrackingResult result = ports.lookup(row);
      times.add((System.nanoTime() - start) / 1_000_000);
      System.out.printf("PORT %s %s %s %d ms%n", c.terminal(), c.container(), result, times.getLast());
      if (!expected.equals(result)) wrong.add(c + " -> " + result);
      if (result.state() == LookupState.FOUND) verify(sheet).write(c.container(), result.eta(), null);
      else verify(sheet, Mockito.never()).write(Mockito.eq(c.container()), any(), any());
    }
    var sorted = times.stream().sorted().toList();
    System.out.printf("PORT correct %d/%d, median %d ms, max %d ms%n",
      CASES.size() - wrong.size(), CASES.size(), sorted.get(sorted.size() / 2), sorted.getLast());
    assertThat(wrong).isEmpty();
  }

  private static Case found(String terminal, int n, int days) {
    return new Case(terminal, container(n), LookupState.FOUND, days);
  }

  private static Case none(String terminal, int n) {
    return new Case(terminal, container(n), LookupState.NO_ETA, null);
  }

  private static Case missing(String terminal, int n) {
    return new Case(terminal, container(n), LookupState.NOT_FOUND, null);
  }

  private static String container(int n) {
    return "DEMO%07d".formatted(n);
  }
}
