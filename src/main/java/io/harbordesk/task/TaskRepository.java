package io.harbordesk.task;

import io.harbordesk.common.util.Ids;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TaskRepository {

  private final JdbcTemplate db;

  public TaskRepository(JdbcTemplate db) {
    this.db = db;
  }

  /**
   * Creates at most one task per confirmation and kind. Callers hold the confirmation row lock;
   * the unique constraint on (confirmation_id, kind) is the final guard.
   */
  public void createIfAbsent(String confirmationId, TaskKind kind, String note) {
    Integer existing = db.queryForObject(
      "select count(*) from task where confirmation_id=? and kind=?",
      Integer.class,
      confirmationId,
      kind.name()
    );
    if (existing != null && existing > 0) return;
    db.update(
      """
      insert into task(id,confirmation_id,kind,owner_name,note,is_open)
      select ?,c.id,?,s.owner_name,?,true from confirmation c join shipment s on s.id=c.shipment_id where c.id=?
      """,
      Ids.newId(),
      kind.name(),
      note,
      confirmationId
    );
  }

  public void closeForConfirmation(String confirmationId) {
    db.update("update task set is_open=false where confirmation_id=?", confirmationId);
  }

  public void closeKind(String confirmationId, TaskKind kind) {
    db.update(
      "update task set is_open=false where confirmation_id=? and kind=?",
      confirmationId,
      kind.name()
    );
  }

  public void closeForShipment(String shipmentId) {
    db.update(
      "update task set is_open=false where confirmation_id in (select id from confirmation where shipment_id=?)",
      shipmentId
    );
  }

  public void reassignOpenTasks(String shipmentId, String owner) {
    db.update(
      "update task set owner_name=? where is_open and confirmation_id in (select id from confirmation where shipment_id=?)",
      owner,
      shipmentId
    );
  }

  public List<TaskView> findOpenByOwner(String owner) {
    return db.query(
      """
      select t.*,c.shipment_id,s.container from task t join confirmation c on c.id=t.confirmation_id
      join shipment s on s.id=c.shipment_id
      where t.is_open and t.owner_name=? order by t.kind,s.id
      """,
      (rs, n) ->
        new TaskView(
          rs.getString("id"),
          rs.getString("confirmation_id"),
          TaskKind.valueOf(rs.getString("kind")),
          rs.getString("owner_name"),
          rs.getString("note"),
          rs.getString("shipment_id"),
          rs.getString("container")
        ),
      owner
    );
  }

  /** Pending confirmations per owner among notices already sent, and how many are past due. */
  public List<OwnerBacklog> backlogByOwner() {
    return db.query(
      """
      select s.owner_name,count(*) as pending,
      sum(case when n.due_at<=current_timestamp then 1 else 0 end) as overdue
      from confirmation c join shipment s on s.id=c.shipment_id join notice n on n.id=c.notice_id
      where c.state='PENDING' and n.delivery='SENT' group by s.owner_name order by s.owner_name
      """,
      (rs, n) ->
        new OwnerBacklog(
          rs.getString("owner_name"),
          rs.getInt("pending"),
          rs.getInt("overdue")
        )
    );
  }
}
