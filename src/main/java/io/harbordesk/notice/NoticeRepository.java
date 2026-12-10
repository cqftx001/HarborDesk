package io.harbordesk.notice;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NoticeRepository {

  private final JdbcTemplate db;

  public NoticeRepository(JdbcTemplate db) {
    this.db = db;
  }

  public Optional<Notice> findById(String id) {
    return db.query("select * from notice where id=?", this::map, id).stream().findFirst();
  }

  public Optional<Notice> findByIdForUpdate(String id) {
    return db
      .query("select * from notice where id=? for update", this::map, id)
      .stream()
      .findFirst();
  }

  public List<Notice> findRecent() {
    return db.query("select * from notice order by created_at desc limit 100", this::map);
  }

  public void insertQueued(String id, String customer, String recipient, String body) {
    db.update(
      "insert into notice(id,customer,recipient,body,delivery) values(?,?,?,?,'QUEUED')",
      id,
      customer,
      recipient,
      body
    );
  }

  public void updateDelivery(String id, DeliveryStatus status) {
    db.update("update notice set delivery=? where id=?", status.name(), id);
  }

  public void markSending(String id) {
    db.update(
      "update notice set delivery='SENDING',sending_since=current_timestamp where id=?",
      id
    );
  }

  public void markSent(String id, OffsetDateTime sentAt, OffsetDateTime dueAt) {
    db.update(
      "update notice set delivery='SENT',sent_at=?,due_at=? where id=?",
      sentAt,
      dueAt,
      id
    );
  }

  /** Sends that never finished are moved to VERIFY instead of being retried blindly. */
  public void moveStuckSendingToVerify(OffsetDateTime startedBefore) {
    db.update(
      "update notice set delivery='VERIFY' where delivery='SENDING' and sending_since<?",
      startedBefore
    );
  }

  public List<String> findQueuedIds(int limit) {
    return db.queryForList(
      "select id from notice where delivery='QUEUED' order by created_at limit ?",
      String.class,
      limit
    );
  }

  /** Sent notices past their deadline that still have a pending container without a follow-up. */
  public List<String> findDueWithoutFollowup(int limit) {
    return db.queryForList(
      """
      select distinct n.id from notice n join confirmation c on c.notice_id=n.id
      where n.delivery='SENT' and n.due_at<=current_timestamp and c.state='PENDING'
      and not exists(select 1 from task t where t.kind='OVERDUE' and t.confirmation_id=c.id) limit ?
      """,
      String.class,
      limit
    );
  }

  private Notice map(ResultSet rs, int n) throws SQLException {
    return new Notice(
      rs.getString("id"),
      rs.getString("customer"),
      rs.getString("recipient"),
      rs.getString("body"),
      DeliveryStatus.valueOf(rs.getString("delivery")),
      rs.getObject("created_at", OffsetDateTime.class),
      rs.getObject("sent_at", OffsetDateTime.class),
      rs.getObject("due_at", OffsetDateTime.class),
      rs.getObject("sending_since", OffsetDateTime.class)
    );
  }
}
