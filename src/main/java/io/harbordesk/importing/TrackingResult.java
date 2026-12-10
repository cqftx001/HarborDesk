package io.harbordesk.importing;

import io.harbordesk.shipment.LookupState;
import java.time.LocalDate;

public record TrackingResult(LookupState state, LocalDate eta) {}
