package io.harbordesk.importing;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImportBatchMapper {

  /** A row waiting for its terminal lookup; payload is the SheetRow as JSON. */
  record PendingLine(String batchId, String shipmentId, String payload, String operator) {}

  record SavedLine(String shipmentId, String payload) {}

  @Select("select operator_name from import_batch where id=#{batchId}")
  Optional<String> findOperator(String batchId);

  @Select("select shipment_id,payload from import_line where batch_id=#{batchId}")
  List<SavedLine> findLines(String batchId);

  @Insert("insert into import_batch(id,operator_name) values(#{batchId},#{operator})")
  void insertBatch(String batchId, String operator);

  /** All rows of a batch (at most 300) in one statement; see ImportBatchMapper.xml. */
  void insertPendingLines(String batchId, List<SavedLine> lines);

  /** Oldest batches first, a few rows at a time so one big batch does not block the others. */
  @Select(
    """
    select l.batch_id,l.shipment_id,l.payload,b.operator_name as operator from import_line l
    join import_batch b on b.id=l.batch_id
    where l.result='PENDING' order by b.created_at,l.shipment_id limit #{limit}
    """
  )
  List<PendingLine> findPending(int limit);

  @Update(
    """
    update import_line set result=#{result},detail=#{detail}
    where batch_id=#{batchId} and shipment_id=#{shipmentId}
    """
  )
  void finishLine(String batchId, String shipmentId, String result, String detail);

  @Select(
    "select shipment_id,result,detail from import_line where batch_id=#{batchId} order by shipment_id"
  )
  List<ImportLine> findProgress(String batchId);
}
