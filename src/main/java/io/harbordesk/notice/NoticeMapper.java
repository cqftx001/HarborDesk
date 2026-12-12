package io.harbordesk.notice;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface NoticeMapper {

  @Select("select * from notice where id=#{id}")
  Optional<Notice> findById(String id);

  @Select("select * from notice where id=#{id} for update")
  Optional<Notice> findByIdForUpdate(String id);

  @Select("select * from notice order by created_at desc limit 100")
  List<Notice> findRecent();

  @Insert(
    """
    insert into notice(id,customer,recipient,body,delivery)
    values(#{id},#{customer},#{recipient},#{body},'QUEUED')
    """
  )
  void insertQueued(String id, String customer, String recipient, String body);

  @Update("update notice set delivery=#{status} where id=#{id}")
  void updateDelivery(String id, DeliveryStatus status);

  @Update("update notice set delivery='SENDING',sending_since=current_timestamp where id=#{id}")
  void markSending(String id);

  @Update("update notice set delivery='SENT',sent_at=#{sentAt},due_at=#{dueAt} where id=#{id}")
  void markSent(String id, OffsetDateTime sentAt, OffsetDateTime dueAt);

  /** Sends that never finished are moved to VERIFY instead of being retried blindly. */
  @Update(
    "update notice set delivery='VERIFY' where delivery='SENDING' and sending_since<#{startedBefore}"
  )
  void moveStuckSendingToVerify(OffsetDateTime startedBefore);

  @Select("select id from notice where delivery='QUEUED' order by created_at limit #{limit}")
  List<String> findQueuedIds(int limit);

  /** Sent notices past their deadline that still have a pending container without a follow-up. */
  @Select(
    """
    select distinct n.id from notice n join confirmation c on c.notice_id=n.id
    where n.delivery='SENT' and n.due_at<=current_timestamp and c.state='PENDING'
    and not exists(select 1 from task t where t.kind='OVERDUE' and t.confirmation_id=c.id)
    limit #{limit}
    """
  )
  List<String> findDueWithoutFollowup(int limit);
}
