package io.harbordesk.reply;

import io.harbordesk.common.util.Ids;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * Per-container readings of a reply that wait for an operator: accept a new date or dismiss.
 * The joined reads share one column list and live in SuggestionMapper.xml.
 */
@Mapper
public interface SuggestionMapper {

  /** One open row of the operator's review table. */
  record ReviewRow(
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

  default void insertOpen(String confirmationId, String messageId, ReplyDecision d) {
    insertOpenWithId(Ids.newId(), confirmationId, messageId, d, d.quote() == null ? "" : d.quote());
  }

  @Insert(
    """
    insert into reply_suggestion(id,confirmation_id,message_id,verdict,proposed_date,reason,quote,status)
    values(#{id},#{confirmationId},#{messageId},#{d.verdict},#{d.proposedDate},#{d.reason},#{quote},'OPEN')
    """
  )
  void insertOpenWithId(
    String id,
    String confirmationId,
    String messageId,
    ReplyDecision d,
    String quote
  );

  /** Open rows whose container is still pending, for one owner. */
  List<ReviewRow> findOpen(String owner);

  /** What the model suggested for one container in one reply, if anything was kept. */
  Optional<ReviewRow> findByReply(String confirmationId, String messageId);

  Optional<ReviewRow> findById(String id);

  /** Locks an open suggestion row and returns it with its container. */
  default Optional<ReviewRow> findOpenForUpdate(String id) {
    return lockOpen(id).flatMap(this::findById);
  }

  @Select("select id from reply_suggestion where id=#{id} and status='OPEN' for update")
  Optional<String> lockOpen(String id);

  @Select(
    "select count(*) from reply_suggestion where confirmation_id=#{confirmationId} and status='OPEN'"
  )
  int countOpen(String confirmationId);

  @Update("update reply_suggestion set status=#{status} where id=#{id}")
  void close(String id, String status);
}
