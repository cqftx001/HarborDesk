package io.harbordesk.notice;

import io.harbordesk.common.util.Ids;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ConfirmationMapper {

  /**
   * Locks the row; confirming, reply matching and the follow-up deadline all go through here.
   * delivery and sent_at belong to the notice, so they are selected as null (see Confirmation).
   */
  @Select(
    """
    select c.*,cast(null as varchar(24)) as delivery,cast(null as timestamp with time zone) as sent_at
    from confirmation c where c.id=#{id} for update
    """
  )
  Optional<Confirmation> findByIdForUpdate(String id);

  default void insertPending(
    String noticeId,
    String shipmentId,
    int revision,
    String terminal,
    LocalDate eta,
    LocalDate receiptDate
  ) {
    insertPendingWithId(Ids.newId(), noticeId, shipmentId, revision, terminal, eta, receiptDate);
  }

  @Insert(
    """
    insert into confirmation(id,notice_id,shipment_id,revision,terminal,eta,receipt_date,state)
    values(#{id},#{noticeId},#{shipmentId},#{revision},#{terminal},#{eta},#{receiptDate},'PENDING')
    """
  )
  void insertPendingWithId(
    String id,
    String noticeId,
    String shipmentId,
    int revision,
    String terminal,
    LocalDate eta,
    LocalDate receiptDate
  );

  @Update("update confirmation set state='CONFIRMED',evidence=#{evidence} where id=#{id}")
  void markConfirmed(String id, String evidence);

  @Update(
    "update confirmation set state='SUPERSEDED' where shipment_id=#{shipmentId} and state<>'SUPERSEDED'"
  )
  void supersedeForShipment(String shipmentId);

  @Update("update confirmation set state='SUPERSEDED' where notice_id=#{noticeId}")
  void supersedeForNotice(String noticeId);

  /** Containers whose plan was replaced, or whose ETA moved, after the notice text was written. */
  @Select(
    """
    select count(*) from confirmation c join shipment s on s.id=c.shipment_id
    where c.notice_id=#{noticeId} and (c.state='SUPERSEDED' or s.eta<>c.eta)
    """
  )
  int countOutdated(String noticeId);

  /** Confirmation ids of a sent notice whose follow-up deadline has passed. */
  @Select(
    """
    select c.id from confirmation c join notice n on n.id=c.notice_id
    where n.id=#{noticeId} and n.delivery='SENT' and n.due_at<=current_timestamp order by c.id
    """
  )
  List<String> findIdsPastDue(String noticeId);

  @Select(
    """
    select c.id as confirmation_id,c.shipment_id,c.receipt_date,c.terminal,s.container,s.customer from confirmation c
    join shipment s on s.id=c.shipment_id where c.notice_id=#{noticeId} order by s.container,c.id
    """
  )
  List<NoticeItem> findItems(String noticeId);

  /** Every plan sent for a shipment, newest first, with the notice's delivery status. */
  @Select(
    """
    select c.*,n.delivery,n.sent_at from confirmation c join notice n on n.id=c.notice_id
    where c.shipment_id=#{shipmentId} order by c.revision desc
    """
  )
  List<Confirmation> findHistory(String shipmentId);
}
