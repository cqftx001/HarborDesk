package io.harbordesk.task;

import io.harbordesk.common.util.Ids;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface TaskMapper {

  /**
   * Opens the one task a confirmation has of each kind: creates it, or opens it again if it was
   * closed. Callers hold the confirmation row lock; the unique constraint on (confirmation_id,
   * kind) is the final guard.
   */
  default void open(String confirmationId, TaskKind kind, String note) {
    if (reopen(confirmationId, kind, note) == 0 && count(confirmationId, kind) == 0) {
      insert(Ids.newId(), confirmationId, kind, note);
    }
  }

  @Update(
    """
    update task set is_open=true,note=#{note},owner_name=
      (select s.owner_name from confirmation c join shipment s on s.id=c.shipment_id
       where c.id=#{confirmationId})
    where confirmation_id=#{confirmationId} and kind=#{kind} and not is_open
    """
  )
  int reopen(String confirmationId, TaskKind kind, String note);

  @Select(
    "select exists(select 1 from task where confirmation_id=#{confirmationId} and kind=#{kind} and is_open)"
  )
  boolean isOpen(String confirmationId, TaskKind kind);

  @Select("select count(*) from task where confirmation_id=#{confirmationId} and kind=#{kind}")
  int count(String confirmationId, TaskKind kind);

  /** The task goes to whoever owns the shipment right now. */
  @Insert(
    """
    insert into task(id,confirmation_id,kind,owner_name,note,is_open)
    select #{id},c.id,#{kind},s.owner_name,#{note},true
    from confirmation c join shipment s on s.id=c.shipment_id where c.id=#{confirmationId}
    """
  )
  void insert(String id, String confirmationId, TaskKind kind, String note);

  @Update("update task set is_open=false where confirmation_id=#{confirmationId}")
  void closeForConfirmation(String confirmationId);

  @Update(
    "update task set is_open=false where confirmation_id=#{confirmationId} and kind=#{kind}"
  )
  void closeKind(String confirmationId, TaskKind kind);

  @Update(
    """
    update task set is_open=false
    where confirmation_id in (select id from confirmation where shipment_id=#{shipmentId})
    """
  )
  void closeForShipment(String shipmentId);

  @Update(
    """
    update task set owner_name=#{owner} where is_open
    and confirmation_id in (select id from confirmation where shipment_id=#{shipmentId})
    """
  )
  void reassignOpenTasks(String shipmentId, String owner);

  @Select(
    """
    select t.*,c.shipment_id,s.container from task t join confirmation c on c.id=t.confirmation_id
    join shipment s on s.id=c.shipment_id
    where t.is_open and t.owner_name=#{owner} order by t.kind,s.id
    """
  )
  List<TaskView> findOpenByOwner(String owner);

  /** Pending confirmations per owner among notices already sent, and how many are past due. */
  @Select(
    """
    select s.owner_name,count(*) as pending,
    sum(case when n.due_at<=current_timestamp then 1 else 0 end) as overdue
    from confirmation c join shipment s on s.id=c.shipment_id join notice n on n.id=c.notice_id
    where c.state='PENDING' and n.delivery='SENT' group by s.owner_name order by s.owner_name
    """
  )
  List<OwnerBacklog> backlogByOwner();
}
