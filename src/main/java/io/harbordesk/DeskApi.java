package io.harbordesk;

import com.campushub.shared.error.BaseException;
import com.campushub.shared.security.AuthenticatedAccount;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class DeskApi {

  record Import(String requestId, List<SheetGateway.Entry> rows) {}

  record Plan(List<String> shipmentIds, LocalDate receiptDate) {}

  record Eta(LocalDate eta, int revision) {}

  record Note(String note) {}

  record Handoff(String owner, String note) {}

  private final Operations ops;
  private final Batches batches;
  private final SheetGateway sheets;
  private final Replies replies;
  private final Dispatch dispatch;
  private final boolean smtp, ai;

  DeskApi(
    Operations ops,
    Batches batches,
    SheetGateway sheets,
    Replies replies,
    Dispatch dispatch,
    @Value("${desk.smtp}") boolean smtp,
    @Value("${desk.ai}") boolean ai
  ) {
    this.dispatch = dispatch;
    this.ops = ops;
    this.batches = batches;
    this.sheets = sheets;
    this.replies = replies;
    this.smtp = smtp;
    this.ai = ai;
  }

  private String name(AuthenticatedAccount p) {
    return ops
      .jdbc()
      .queryForObject(
        "select username from auth.accounts where id=?",
        String.class,
        p.accountId()
      );
  }

  @GetMapping("/desk")
  Map<String, Object> me(@AuthenticationPrincipal AuthenticatedAccount p) {
    var account = ops.one("select username,email,email_verified_at from auth.accounts where id=?", p.accountId());
    return Map.of(
      "user", account.get("username"),
      "email", Objects.toString(account.get("email"), ""),
      "emailVerified", account.get("email_verified_at") != null,
      "manager",
      p.roles().contains("MANAGER"),
      "smtp",
      smtp,
      "ai",
      ai
    );
  }

  @GetMapping("/sheet/preview")
  Object preview() throws Exception {
    return sheets.preview();
  }

  @PostMapping("/sheet/sync")
  void sync() throws Exception {
    sheets.sync(ops);
  }

  @PostMapping("/batches")
  Object batch(
    @RequestBody Import i,
    @AuthenticationPrincipal AuthenticatedAccount p
  ) throws Exception {
    return Map.of("id", batches.submit(i.requestId(), i.rows(), name(p)));
  }

  @GetMapping("/batches/{id}")
  Object progress(@PathVariable String id) {
    return ops
      .jdbc()
      .queryForList(
        "select shipment_id,result,detail from import_line where batch_id=? order by shipment_id",
        id
      );
  }

  @GetMapping("/shipments")
  Object board(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "0") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return ops.list(q, page, size);
  }

  @GetMapping("/shipments/{id}")
  Object detail(@PathVariable String id) {
    return Map.of(
      "shipment",
      ops.one("select * from shipment where id=?", id),
      "history",
      ops.jdbc().queryForList(
        """
        select c.*,n.delivery,n.sent_at,n.body from confirmation c join notice n on n.id=c.notice_id where c.shipment_id=? order by c.revision desc
        """,
        id
      ),
      "replies",
      ops.jdbc().queryForList(
        """
        select r.message_id,r.body,r.created_at from reply r join confirmation c on c.notice_id=r.notice_id where c.shipment_id=? order by r.created_at desc
        """,
        id
      ),
      "handoffs",
      ops
        .jdbc()
        .queryForList(
          "select * from handoff where shipment_id=? order by created_at desc",
          id
        )
    );
  }

  @PutMapping("/shipments/{id}/eta")
  void eta(@PathVariable String id, @RequestBody Eta body) {
    ops.updateEta(id, body.eta(), body.revision());
  }

  @PostMapping("/shipments/{id}/handoff")
  @Transactional
  public void handoff(
    @PathVariable String id,
    @RequestBody Handoff h,
    @AuthenticationPrincipal AuthenticatedAccount p
  ) {
    if (
      !Operations.valid(h.note(), 800) || !Operations.valid(h.owner(), 64)
    ) throw Operations.bad("请填写接手人和交接说明");
    ops.one(
      "select id from auth.accounts where username=? and enabled=true",
      h.owner()
    );
    ops.one("select id from shipment where id=? for update", id);
    ops
      .jdbc()
      .update("update shipment set owner_name=? where id=?", h.owner(), id);
    ops
      .jdbc()
      .update(
        "update task set owner_name=? where is_open and confirmation_id in (select id from confirmation where shipment_id=?)",
        h.owner(),
        id
      );
    ops
      .jdbc()
      .update(
        "insert into handoff(id,shipment_id,author,owner_name,note) values(?,?,?,?,?)",
        Operations.id(),
        id,
        name(p),
        h.owner(),
        h.note()
      );
  }

  @PostMapping("/notices")
  Object notify(@RequestBody Plan p) {
    return Map.of("id", ops.notifyCustomer(p.shipmentIds(), p.receiptDate()));
  }

  @GetMapping("/notices")
  Object notices() {
    return ops
      .jdbc()
      .queryForList("select * from notice order by created_at desc limit 100");
  }

  record DeliveryCheck(boolean accepted) {}

  @PostMapping("/notices/{id}/delivery-check")
  void deliveryCheck(
    @PathVariable String id,
    @RequestBody DeliveryCheck check
  ) {
    dispatch.reconcile(id, check.accepted());
  }

  @PostMapping("/notices/{id}/replies")
  Object reply(
    @PathVariable String id,
    @RequestBody Replies.Incoming r
  ) throws Exception {
    return Map.of("decisions", replies.apply(id, r));
  }

  @PostMapping("/confirmations/{id}/confirm")
  void confirm(@PathVariable String id, @RequestBody Note note) {
    ops.confirm(id, note.note());
  }

  @GetMapping("/tasks")
  Object tasks(@AuthenticationPrincipal AuthenticatedAccount p) {
    return ops.jdbc().queryForList(
      """
      select t.*,c.shipment_id,s.container from task t join confirmation c on c.id=t.confirmation_id join shipment s on s.id=c.shipment_id
      where is_open and t.owner_name=? order by t.kind,s.id
      """,
      name(p)
    );
  }

  @GetMapping("/reports/today")
  Object report() {
    return ops.jdbc().queryForList(
      """
      select s.owner_name,count(*) as pending,
      sum(case when n.due_at<=current_timestamp then 1 else 0 end) as overdue
      from confirmation c join shipment s on s.id=c.shipment_id join notice n on n.id=c.notice_id
      where c.state='PENDING' and n.delivery='SENT' group by s.owner_name order by s.owner_name
      """
    );
  }
}

@RestControllerAdvice
class ApiErrors {

  @ExceptionHandler(BaseException.class)
  ResponseEntity<?> auth(BaseException e) {
    return ResponseEntity.status(e.getErrorCode().getHttpStatus()).body(
      Map.of("code", e.getErrorCode().getCode(), "message", e.getMessage())
    );
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<?> conflict() {
    return ResponseEntity.status(409).body(
      Map.of("message", "记录已变化，请刷新后重试")
    );
  }
}
