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

  /** Back to the start, including the publish, so the next scan sends it again. */
  @Update("update notice set delivery='QUEUED',published_at=null where id=#{id}")
  void requeue(String id);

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

  /**
   * Queued notices the broker never confirmed, or confirmed so long ago that the message must have
   * failed. A notice merely waiting its turn in a busy queue is not published again.
   */
  @Select(
    """
    select id from notice where delivery='QUEUED'
    and (published_at is null and created_at<#{unconfirmedBefore} or published_at<#{confirmedBefore})
    order by created_at limit #{limit}
    """
  )
  List<String> findUnpublishedIds(
    OffsetDateTime unconfirmedBefore,
    OffsetDateTime confirmedBefore,
    int limit
  );

  @Update("update notice set published_at=#{at} where id=#{id}")
  void markPublished(String id, OffsetDateTime at);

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
