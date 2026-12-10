package io.harbordesk.shipment;

import java.time.LocalDate;

/** A sheet row plus its terminal lookup result, ready to become a shipment. */
public record NewShipment(
  String id,
  String container,
  String customer,
  String recipient,
  String terminal,
  LocalDate eta,
  LookupState lookupState
) {}
