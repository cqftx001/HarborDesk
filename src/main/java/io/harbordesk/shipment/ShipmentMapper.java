package io.harbordesk.shipment;

import io.harbordesk.common.util.Ids;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** Shipment SQL. Reads that join the current confirmation live in ShipmentMapper.xml. */
@Mapper
public interface ShipmentMapper {

  @Select("select * from shipment where id=#{id}")
  Optional<Shipment> findById(String id);

  Optional<ShipmentSnapshot> findSnapshot(String id);

  /** Locks the row until the surrounding transaction ends. */
  @Select("select * from shipment where id=#{id} for update")
  Optional<Shipment> findByIdForUpdate(String id);

  @Insert(
    """
    insert into shipment(id,container,customer,recipient,terminal,eta,lookup_state,owner_name,created_by)
    values(#{s.id},#{s.container},#{s.customer},#{s.recipient},#{s.terminal},#{s.eta},#{s.lookupState},
    #{operator},#{operator})
    """
  )
  int insert(NewShipment s, String operator);

  /** Records a newly sent plan: new revision, new receipt date, change note cleared. */
  @Update(
    """
    update shipment set revision=#{revision},receipt_date=#{receiptDate},change_note=null
    where id=#{id}
    """
  )
  void savePlan(String id, int revision, LocalDate receiptDate);

  @Update(
    """
    update shipment set eta=#{eta},lookup_state='FOUND',revision=revision+1,change_note=#{changeNote}
    where id=#{id}
    """
  )
  void updateEta(String id, LocalDate eta, String changeNote);

  @Update(
    """
    update shipment set lookup_state=#{state},revision=revision+1
    where id=#{id} and revision=#{expectedRevision}
    """
  )
  int updateLookupState(String id, LookupState state, int expectedRevision);

  @Update(
    """
    update shipment set terminal=#{terminal},eta=#{eta},lookup_state='FOUND',
    revision=revision+1,receipt_date=null,change_note=null where id=#{id}
    """
  )
  void updateTerminal(String id, String terminal, LocalDate eta);

  @Update("update shipment set owner_name=#{owner} where id=#{id}")
  void updateOwner(String id, String owner);

  /** A queued notice was cancelled; ask for a new one for its still-pending shipments. */
  @Update(
    """
    update shipment set change_note='请重新生成通知' where id in
    (select shipment_id from confirmation where notice_id=#{noticeId} and state='PENDING')
    """
  )
  void requestNewNotice(String noticeId);

  /** Shipments that still need work: not planned yet, waiting for the customer, or to re-plan. */
  List<ShipmentSummary> findUnfinished(int limit);

  /** Newest first, starting after the cursor row. Every condition is optional. */
  List<ShipmentSummary> findHistory(
    String container,
    String customer,
    OffsetDateTime from,
    OffsetDateTime before,
    HistoryCursor cursor,
    int limit
  );

  List<ShipmentSummary> findSummaries(List<String> ids);

  /** Arriving within the dates and waiting for a first or a new notice. */
  List<Shipment> findArriving(LocalDate from, LocalDate to);

  default void insertHandoff(String shipmentId, String author, String owner, String note) {
    insertHandoffWithId(Ids.newId(), shipmentId, author, owner, note);
  }

  @Insert(
    """
    insert into handoff(id,shipment_id,author,owner_name,note)
    values(#{id},#{shipmentId},#{author},#{owner},#{note})
    """
  )
  void insertHandoffWithId(String id, String shipmentId, String author, String owner, String note);

  @Select("select * from handoff where shipment_id=#{shipmentId} order by created_at desc")
  List<Handoff> findHandoffs(String shipmentId);
}
