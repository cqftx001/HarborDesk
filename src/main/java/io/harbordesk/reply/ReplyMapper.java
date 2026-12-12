package io.harbordesk.reply;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ReplyMapper {

  /** A reply already processed: which notice it answered, its text and the stored decisions. */
  record StoredReply(String noticeId, String body, String decisionJson) {}

  @Select(
    "select notice_id,body,decision as decision_json from reply where message_id=#{messageId}"
  )
  Optional<StoredReply> findByMessageId(String messageId);

  @Insert(
    """
    insert into reply(message_id,notice_id,body,decision)
    values(#{messageId},#{noticeId},#{body},#{decisionJson})
    """
  )
  void insert(String messageId, String noticeId, String body, String decisionJson);

  @Select(
    """
    select r.message_id,r.body,r.created_at from reply r join confirmation c on c.notice_id=r.notice_id
    where c.shipment_id=#{shipmentId} order by r.created_at desc
    """
  )
  List<ReplyView> findByShipment(String shipmentId);
}
