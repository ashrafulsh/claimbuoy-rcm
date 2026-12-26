package io.claimbuoy.ledger.domain;

import java.time.LocalDate;
import java.util.Set;

public final class Period {

  private Period() {}

  public static LocalDate monthOf(LocalDate day) {
    return day.withDayOfMonth(1);
  }

  public static boolean isOver(LocalDate month, LocalDate today) {
    return !today.isBefore(month.plusMonths(1));
  }

  public static LocalDate dayFor(LocalDate asked, Set<LocalDate> closed) {
    LocalDate month = monthOf(asked);
    if (!closed.contains(month)) {
      return asked;
    }
    while (closed.contains(month)) {
      month = month.plusMonths(1);
    }
    return month;
  }
}
