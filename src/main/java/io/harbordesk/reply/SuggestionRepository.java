package io.harbordesk.reply;

import io.harbordesk.common.util.Ids;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Per-container readings of a reply that wait for an operator: accept a new date or dismiss. */
@Repository
public class SuggestionRepository {

  /** One open row of the operator's review table. */
  public record ReviewRow(
    String id,
    String confirmationId,
    String shipmentId,
    String container,
    String customer,
    LocalDate receiptDate,
    String verdict,
    LocalDate proposedDate,
    String reason,
    String quote,
    String messageId
  ) {}

  private final JdbcTemplate db;

  public SuggestionRepository(JdbcTemplate db) {
    this.db = db;
  }

  public void insertOpen(String confirmationId, String messageId, ReplyDecision d) {
    db.update(
      """
      insert into reply_suggestion(id,confirmation_id,message_id,verdict,proposed_date,reason,quote,status)
      values(?,?,?,?,?,?,?,'OPEN')
      """,
      Ids.newId(),
      confirmationId,
      messageId,
      d.verdict(),
      d.proposedDate(),
      d.reason(),
      d.quote() == null ? "" : d.quote()
    );
  }

  /** Open rows whose container is still pending, for one owner. */
  public List<ReviewRow> findOpen(String owner) {
    return db.query(
      """
      select g.*,c.shipment_id,c.receipt_date,s.container,s.customer from reply_suggestion g
      join confirmation c on c.id=g.confirmation_id join shipment s on s.id=c.shipment_id
      where g.status='OPEN' and c.state='PENDING' and s.owner_name=?
      order by g.created_at,s.container
      """,
      this::map,
      owner
    );
  }

  /** What the model suggested for one container in one reply, if anything was kept. */
  public Optional<ReviewRow> findByReply(String confirmationId, String messageId) {
    return db
      .query(
        """
        select g.*,c.shipment_id,c.receipt_date,s.container,s.customer from reply_suggestion g
        join confirmation c on c.id=g.confirmation_id join shipment s on s.id=c.shipment_id
        where g.confirmation_id=? and g.message_id=?
        """,
        this::map,
        confirmationId,
        messageId
      )
      .stream()
      .findFirst();
  }

  /** Locks an open suggestion row and returns it with its container. */
  public Optional<ReviewRow> findOpenForUpdate(String id) {
    List<String> locked = db.queryForList(
      "select id from reply_suggestion where id=? and status='OPEN' for update",
      String.class,
      id
    );
    if (locked.isEmpty()) return Optional.empty();
    return db
      .query(
        """
        select g.*,c.shipment_id,c.receipt_date,s.container,s.customer from reply_suggestion g
        join confirmation c on c.id=g.confirmation_id join shipment s on s.id=c.shipment_id
        where g.id=?
        """,
        this::map,
        id
      )
      .stream()
      .findFirst();
  }

  private ReviewRow map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new ReviewRow(
      rs.getString("id"),
      rs.getString("confirmation_id"),
      rs.getString("shipment_id"),
      rs.getString("container"),
      rs.getString("customer"),
      rs.getObject("receipt_date", LocalDate.class),
      rs.getString("verdict"),
      rs.getObject("proposed_date", LocalDate.class),
      rs.getString("reason"),
      rs.getString("quote"),
      rs.getString("message_id")
    );
  }

  public void close(String id, String status) {
    db.update("update reply_suggestion set status=? where id=?", status, id);
  }
}
