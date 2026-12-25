package io.claimbuoy.billing.domain;

import java.time.LocalDate;

public record Days(LocalDate first, LocalDate last) {

  public Days {
    if (!areInOrder(first, last)) {
      throw new IllegalArgumentException("a period has a first day and does not end before it");
    }
  }

  public static boolean areInOrder(LocalDate first, LocalDate last) {
    return first != null && (last == null || !last.isBefore(first));
  }

  public String text() {
    return first + " to " + (last == null ? "open" : last);
  }

  public boolean overlaps(Days other) {
    return contains(other.first) || other.contains(first);
  }

  public boolean contains(LocalDate day) {
    return !day.isBefore(first) && (last == null || !day.isAfter(last));
  }
}
