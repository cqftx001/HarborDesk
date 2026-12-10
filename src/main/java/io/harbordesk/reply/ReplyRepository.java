package io.harbordesk.reply;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReplyRepository {

  /** A reply already processed: which notice it answered, its text and the stored decisions. */
  public record StoredReply(String noticeId, String body, String decisionJson) {}

  private final JdbcTemplate db;

  public ReplyRepository(JdbcTemplate db) {
    this.db = db;
  }

  public Optional<StoredReply> findByMessageId(String messageId) {
    return db
      .query(
        "select notice_id,body,decision from reply where message_id=?",
        (rs, n) ->
          new StoredReply(
            rs.getString("notice_id"),
            rs.getString("body"),
            rs.getString("decision")
          ),
        messageId
      )
      .stream()
      .findFirst();
  }

  public void insert(String messageId, String noticeId, String body, String decisionJson) {
    db.update(
      "insert into reply(message_id,notice_id,body,decision) values(?,?,?,?)",
      messageId,
      noticeId,
      body,
      decisionJson
    );
  }

  public List<ReplyView> findByShipment(String shipmentId) {
    return db.query(
      """
      select r.message_id,r.body,r.created_at from reply r join confirmation c on c.notice_id=r.notice_id
      where c.shipment_id=? order by r.created_at desc
      """,
      (rs, n) ->
        new ReplyView(
          rs.getString("message_id"),
          rs.getString("body"),
          rs.getObject("created_at", OffsetDateTime.class)
        ),
      shipmentId
    );
  }
}
