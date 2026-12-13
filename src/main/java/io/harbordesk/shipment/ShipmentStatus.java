package io.harbordesk.shipment;

/** Where a shipment stands, as shown in the cargo sheet and the ledger. */
public enum ShipmentStatus {
  UNAVAILABLE("查询失败"),
  NOT_FOUND("未查到"),
  NO_ETA("暂无 ETA"),
  /** ETA known, customer not asked yet. */
  READY("待通知"),
  SENDING("待发送"),
  WAITING("待回复"),
  /** No confirmation before the deadline. The sheet colours the container red on this text. */
  OVERDUE("超时未确认"),
  /** The customer's answer, or whether the email went out, needs a person. */
  CHECK("待核实"),
  CONFIRMED("已确认"),
  /** The agreed date no longer works; a new notice is needed. */
  REPLAN("需重新安排");

  private final String label;

  ShipmentStatus(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
