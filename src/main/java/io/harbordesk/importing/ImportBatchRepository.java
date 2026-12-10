package io.harbordesk.importing;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ImportBatchRepository {

  /** A row waiting for its terminal lookup; payload is the SheetRow as JSON. */
  public record PendingLine(String batchId, String shipmentId, String payload, String operator) {}

  public record SavedLine(String shipmentId, String payload) {}

  private final JdbcTemplate db;

  public ImportBatchRepository(JdbcTemplate db) {
    this.db = db;
  }

  public Optional<String> findOperator(String batchId) {
    return db
      .queryForList("select operator_name from import_batch where id=?", String.class, batchId)
      .stream()
      .findFirst();
  }

  public List<SavedLine> findLines(String batchId) {
    return db.query(
      "select shipment_id,payload from import_line where batch_id=?",
      (rs, n) -> new SavedLine(rs.getString("shipment_id"), rs.getString("payload")),
      batchId
    );
  }

  public void insertBatch(String batchId, String operator) {
    db.update("insert into import_batch(id,operator_name) values(?,?)", batchId, operator);
  }

  public void insertPendingLine(String batchId, String shipmentId, String payload) {
    db.update(
      "insert into import_line(batch_id,shipment_id,payload,result) values(?,?,?,'PENDING')",
      batchId,
      shipmentId,
      payload
    );
  }

  /** Oldest batches first, a few rows at a time so one big batch does not block the others. */
  public List<PendingLine> findPending(int limit) {
    return db.query(
      """
      select l.batch_id,l.shipment_id,l.payload,b.operator_name from import_line l
      join import_batch b on b.id=l.batch_id
      where l.result='PENDING' order by b.created_at,l.shipment_id limit ?
      """,
      (rs, n) ->
        new PendingLine(
          rs.getString("batch_id"),
          rs.getString("shipment_id"),
          rs.getString("payload"),
          rs.getString("operator_name")
        ),
      limit
    );
  }

  public void finishLine(String batchId, String shipmentId, String result, String detail) {
    db.update(
      "update import_line set result=?,detail=? where batch_id=? and shipment_id=?",
      result,
      detail,
      batchId,
      shipmentId
    );
  }

  public List<ImportLine> findProgress(String batchId) {
    return db.query(
      "select shipment_id,result,detail from import_line where batch_id=? order by shipment_id",
      (rs, n) ->
        new ImportLine(rs.getString("shipment_id"), rs.getString("result"), rs.getString("detail")),
      batchId
    );
  }
}
