package io.harbordesk.common.util;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Dates mean days on the China calendar, whatever zone the server runs in. */
public final class DeskCalendar {

  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  private DeskCalendar() {}

  public static LocalDate today() {
    return LocalDate.now(ZONE);
  }

  public static OffsetDateTime startOf(LocalDate day) {
    return day.atStartOfDay(ZONE).toOffsetDateTime();
  }
}
