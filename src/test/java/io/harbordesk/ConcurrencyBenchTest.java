package io.harbordesk;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.NoticeDispatcher;
import io.harbordesk.notice.NoticeService;
import io.harbordesk.shipment.LookupState;
import io.harbordesk.shipment.NewShipment;
import io.harbordesk.shipment.ShipmentService;
import io.harbordesk.task.TaskKind;
import io.harbordesk.task.TaskRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Race benchmark, not part of the normal suite. Each round starts, at the same instant, two
 * overdue sweeps (delayed message + scheduled scan) and one manual confirmation of the same
 * container. A correct outcome is: CONFIRMED, at most one task row, and no open task left.
 *
 * <p>Mode "locked" calls the real code (select ... for update on the confirmation row). Mode
 * "nolock" repeats the same steps with plain selects, as the control.
 *
 * <p>Run: mvn test -Dtest=ConcurrencyBenchTest -Dbench=true -Dbench.rounds=500 -Dbench.db=jdbc:...
 */
@EnabledIfSystemProperty(named = "bench", matches = "true")
@SpringBootTest(
  properties = {
    "spring.datasource.url=${bench.db:jdbc:h2:mem:bench;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${bench.user:sa}",
    "spring.datasource.password=${bench.password:}",
    "spring.datasource.hikari.maximum-pool-size=20",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.followup=PT0S",
    "desk.ai=false",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class ConcurrencyBenchTest {

  @Autowired ShipmentService shipments;
  @Autowired NoticeService notices;
  @Autowired NoticeDispatcher dispatcher;
  @Autowired TaskRepository tasks;
  @Autowired TransactionTemplate tx;
  @Autowired JdbcTemplate db;

  final LocalDate eta = LocalDate.of(2027, 1, 5);

  @Test
  void race() throws Exception {
    int rounds = Integer.getInteger("bench.rounds", 500);
    System.out.println("BENCH db=" + db.queryForObject("select version()", String.class));
    for (String mode : List.of("locked", "nolock")) run(mode, rounds);
  }

  private void run(String mode, int rounds) throws Exception {
    int overdueFirst = 0, duplicateTasks = 0, staleOpenTasks = 0, notConfirmed = 0, errors = 0;
    boolean locked = mode.equals("locked");
    try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
      for (int r = 0; r < rounds; r++) {
        String id = Ids.newId();
        shipments.create(
          List.of(new NewShipment(id, "B" + id.substring(0, 8), "Acme", "ops@example.invalid", "W182", eta, LookupState.FOUND)),
          "operator"
        );
        String notice = notices.createNotice(List.of(id), eta.plusDays(2));
        dispatcher.deliver(notice);
        String item = db.queryForObject(
          "select id from confirmation where notice_id=?", String.class, notice);

        CountDownLatch start = new CountDownLatch(1);
        List<Callable<Void>> jobs = List.of(
          () -> { start.await(); jitter(); if (locked) dispatcher.markOverdue(notice); else overdueNoLock(item); return null; },
          () -> { start.await(); jitter(); if (locked) dispatcher.markOverdue(notice); else overdueNoLock(item); return null; },
          () -> { start.await(); jitter(); if (locked) notices.confirm(item, "客户电话确认"); else confirmNoLock(item); return null; }
        );
        List<Future<Void>> running = new ArrayList<>();
        for (var job : jobs) running.add(pool.submit(job));
        start.countDown();
        for (var f : running) {
          try { f.get(10, TimeUnit.SECONDS); } catch (Exception e) { errors++; }
        }
        int rows = db.queryForObject("select count(*) from task where confirmation_id=?", Integer.class, item);
        int open = db.queryForObject("select count(*) from task where confirmation_id=? and is_open", Integer.class, item);
        String state = db.queryForObject("select state from confirmation where id=?", String.class, item);
        if (rows >= 1) overdueFirst++;
        if (rows > 1) duplicateTasks++;
        if (open > 0) staleOpenTasks++;
        if (!"CONFIRMED".equals(state)) notConfirmed++;
      }
    }
    System.out.printf(
      "BENCH mode=%s rounds=%d threadsPerRound=3 overdueTaskCreatedRounds=%d duplicateTaskRounds=%d staleOpenTaskRounds=%d notConfirmed=%d failedCalls=%d%n",
      mode, rounds, overdueFirst, duplicateTasks, staleOpenTasks, notConfirmed, errors);
  }

  /** Random 0-2 ms start offset so every interleaving order occurs, not just one. */
  private static void jitter() {
    java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.ThreadLocalRandom.current().nextLong(2_000_000));
  }

  /** markOverdue without the row lock: plain read of the state, then create the task. */
  private void overdueNoLock(String item) {
    tx.executeWithoutResult(s -> {
      String state = db.queryForObject("select state from confirmation where id=?", String.class, item);
      if ("PENDING".equals(state)) tasks.createIfAbsent(item, TaskKind.OVERDUE, "收货安排仍待客户确认");
    });
  }

  /** confirm without the row lock: plain read, mark confirmed, close tasks. */
  private void confirmNoLock(String item) {
    tx.executeWithoutResult(s -> {
      String state = db.queryForObject("select state from confirmation where id=?", String.class, item);
      if (!"PENDING".equals(state)) return;
      db.update("update confirmation set state='CONFIRMED', evidence=? where id=?", "客户电话确认", item);
      tasks.closeForConfirmation(item);
    });
  }
}
