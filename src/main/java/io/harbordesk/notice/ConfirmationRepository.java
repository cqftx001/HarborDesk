package io.harbordesk.notice;

import io.harbordesk.common.util.Ids;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ConfirmationRepository {

  private final JdbcTemplate db;

  public ConfirmationRepository(JdbcTemplate db) {
    this.db = db;
  }

  /** Locks the row; confirming, reply matching and the follow-up deadline all go through here. */
  public Optional<Confirmation> findByIdForUpdate(String id) {
    return db
      .query("select * from confirmation where id=? for update", (rs, n) -> map(rs, false), id)
      .stream()
      .findFirst();
  }

  public void insertPending(
    String noticeId,
    String shipmentId,
    int revision,
    String terminal,
    LocalDate eta,
    LocalDate receiptDate
  ) {
    db.update(
      "insert into confirmation(id,notice_id,shipment_id,revision,terminal,eta,receipt_date,state) values(?,?,?,?,?,?,?,'PENDING')",
      Ids.newId(),
      noticeId,
      shipmentId,
      revision,
      terminal,
      eta,
      receiptDate
    );
  }

  public void markConfirmed(String id, String evidence) {
    db.update(
      "update confirmation set state='CONFIRMED',evidence=? where id=?",
      evidence,
      id
    );
  }

  public void supersedeForShipment(String shipmentId) {
    db.update(
      "update confirmation set state='SUPERSEDED' where shipment_id=? and state<>'SUPERSEDED'",
      shipmentId
    );
  }

  public void supersedeForNotice(String noticeId) {
    db.update("update confirmation set state='SUPERSEDED' where notice_id=?", noticeId);
  }

  public int countSuperseded(String noticeId) {
    Integer count = db.queryForObject(
      "select count(*) from confirmation where notice_id=? and state='SUPERSEDED'",
      Integer.class,
      noticeId
    );
    return count == null ? 0 : count;
  }

  /** Confirmation ids of a sent notice whose follow-up deadline has passed. */
  public List<String> findIdsPastDue(String noticeId) {
    return db.queryForList(
      """
      select c.id from confirmation c join notice n on n.id=c.notice_id
      where n.id=? and n.delivery='SENT' and n.due_at<=current_timestamp order by c.id
      """,
      String.class,
      noticeId
    );
  }

  public List<NoticeItem> findItems(String noticeId) {
    return db.query(
      """
      select c.id,c.shipment_id,c.receipt_date,c.terminal,s.container,s.customer from confirmation c
      join shipment s on s.id=c.shipment_id where c.notice_id=? order by s.container,c.id
      """,
      (rs, n) ->
        new NoticeItem(
          rs.getString("id"),
          rs.getString("shipment_id"),
          rs.getString("container"),
          rs.getString("customer"),
          rs.getString("terminal"),
          rs.getObject("receipt_date", LocalDate.class)
        ),
      noticeId
    );
  }

  /** Every plan sent for a shipment, newest first, with the notice's delivery status. */
  public List<Confirmation> findHistory(String shipmentId) {
    return db.query(
      """
      select c.*,n.delivery,n.sent_at from confirmation c join notice n on n.id=c.notice_id
      where c.shipment_id=? order by c.revision desc
      """,
      (rs, n) -> map(rs, true),
      shipmentId
    );
  }

  private Confirmation map(ResultSet rs, boolean withNotice) throws SQLException {
    String delivery = withNotice ? rs.getString("delivery") : null;
    return new Confirmation(
      rs.getString("id"),
      rs.getString("notice_id"),
      rs.getString("shipment_id"),
      rs.getInt("revision"),
      rs.getString("terminal"),
      rs.getObject("eta", LocalDate.class),
      rs.getObject("receipt_date", LocalDate.class),
      ConfirmationState.valueOf(rs.getString("state")),
      rs.getString("evidence"),
      delivery == null ? null : DeliveryStatus.valueOf(delivery),
      withNotice ? rs.getObject("sent_at", OffsetDateTime.class) : null
    );
  }
}
