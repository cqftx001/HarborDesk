package io.harbordesk.shipment;

import io.harbordesk.common.util.Ids;
import io.harbordesk.notice.ConfirmationState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ShipmentRepository {

  private final JdbcTemplate db;

  public ShipmentRepository(JdbcTemplate db) {
    this.db = db;
  }

  public Optional<Shipment> findById(String id) {
    return db.query("select * from shipment where id=?", this::map, id).stream().findFirst();
  }

  /** Locks the row until the surrounding transaction ends. */
  public Optional<Shipment> findByIdForUpdate(String id) {
    return db
      .query("select * from shipment where id=? for update", this::map, id)
      .stream()
      .findFirst();
  }

  public int insert(NewShipment s, String operator) {
    return db.update(
      "insert into shipment(id,container,customer,recipient,terminal,eta,lookup_state,owner_name,created_by) values(?,?,?,?,?,?,?,?,?)",
      s.id(),
      s.container(),
      s.customer(),
      s.recipient(),
      s.terminal(),
      s.eta(),
      s.lookupState().name(),
      operator,
      operator
    );
  }

  /** Records a newly sent plan: new revision, new receipt date, change note cleared. */
  public void savePlan(String id, int revision, LocalDate receiptDate) {
    db.update(
      "update shipment set revision=?,receipt_date=?,change_note=null where id=?",
      revision,
      receiptDate,
      id
    );
  }

  public void updateEta(String id, LocalDate eta, String changeNote) {
    db.update(
      "update shipment set eta=?,lookup_state='FOUND',revision=revision+1,change_note=? where id=?",
      eta,
      changeNote,
      id
    );
  }

  public void updateLookupState(String id, LookupState state, int expectedRevision) {
    db.update(
      "update shipment set lookup_state=?,revision=revision+1 where id=? and revision=?",
      state.name(),
      id,
      expectedRevision
    );
  }

  public void updateOwner(String id, String owner) {
    db.update("update shipment set owner_name=? where id=?", owner, id);
  }

  /** A queued notice was cancelled; ask for a new one for its still-pending shipments. */
  public void requestNewNotice(String noticeId) {
    db.update(
      "update shipment set change_note='请重新生成通知' where id in (select shipment_id from confirmation where notice_id=? and state='PENDING')",
      noticeId
    );
  }

  public List<ShipmentSummary> search(String query, int page, int size) {
    String like = "%" + query.toLowerCase(java.util.Locale.ROOT) + "%";
    return db.query(
      SUMMARY_SELECT +
      """
      where lower(s.container) like ? or lower(s.customer) like ? or lower(s.owner_name) like ?
      order by s.created_at desc,s.id limit ? offset ?
      """,
      this::mapSummary,
      like,
      like,
      like,
      size,
      page * size
    );
  }

  public List<ShipmentSummary> findAllSummaries() {
    return db.query(SUMMARY_SELECT + " order by s.id", this::mapSummary);
  }

  public void insertHandoff(String shipmentId, String author, String owner, String note) {
    db.update(
      "insert into handoff(id,shipment_id,author,owner_name,note) values(?,?,?,?,?)",
      Ids.newId(),
      shipmentId,
      author,
      owner,
      note
    );
  }

  public List<Handoff> findHandoffs(String shipmentId) {
    return db.query(
      "select * from handoff where shipment_id=? order by created_at desc",
      (rs, n) ->
        new Handoff(
          rs.getString("id"),
          rs.getString("shipment_id"),
          rs.getString("author"),
          rs.getString("owner_name"),
          rs.getString("note"),
          rs.getObject("created_at", OffsetDateTime.class)
        ),
      shipmentId
    );
  }

  private static final String SUMMARY_SELECT = """
    select s.*, c.state as confirmation_state, c.id as confirmation_id from shipment s
    left join confirmation c on c.shipment_id=s.id and c.state<>'SUPERSEDED'
    """;

  private Shipment map(ResultSet rs, int n) throws SQLException {
    return new Shipment(
      rs.getString("id"),
      rs.getString("container"),
      rs.getString("customer"),
      rs.getString("recipient"),
      rs.getString("terminal"),
      rs.getObject("eta", LocalDate.class),
      LookupState.valueOf(rs.getString("lookup_state")),
      rs.getObject("receipt_date", LocalDate.class),
      rs.getInt("revision"),
      rs.getString("change_note"),
      rs.getString("owner_name"),
      rs.getString("created_by"),
      rs.getObject("created_at", OffsetDateTime.class)
    );
  }

  private ShipmentSummary mapSummary(ResultSet rs, int n) throws SQLException {
    return new ShipmentSummary(
      rs.getString("id"),
      rs.getString("container"),
      rs.getString("customer"),
      rs.getString("terminal"),
      rs.getObject("eta", LocalDate.class),
      LookupState.valueOf(rs.getString("lookup_state")),
      rs.getString("change_note"),
      rs.getString("owner_name"),
      ConfirmationState.fromNullable(rs.getString("confirmation_state")),
      rs.getString("confirmation_id")
    );
  }
}
