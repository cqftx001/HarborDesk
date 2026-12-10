package io.harbordesk.shipment;

/** Result of looking a container up at its terminal. */
public enum LookupState {
  FOUND,
  NOT_FOUND,
  NO_ETA,
  UNAVAILABLE,
}
