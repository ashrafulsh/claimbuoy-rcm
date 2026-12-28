package io.claimbuoy.ledger.domain.posting;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class BusinessDays {

  public static final int MATCHES_WITHIN = 3;
  public static final int LATE_AFTER = 4;
  private static final int WEEK = 7;
  private static final int WORKING = 5;
  private static final Set<DayOfWeek> WEEKEND = Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);

  private BusinessDays() {}

  public static long between(LocalDate one, LocalDate other) {
    LocalDate first = one.isBefore(other) ? one : other;
    LocalDate last = one.isBefore(other) ? other : one;
    long weeks = ChronoUnit.DAYS.between(first, last) / WEEK;
    return weeks * WORKING
        + first
            .plusWeeks(weeks)
            .plusDays(1)
            .datesUntil(last.plusDays(1))
            .filter(day -> !WEEKEND.contains(day.getDayOfWeek()))
            .count();
  }

  public static boolean match(LocalDate paid, LocalDate arrived) {
    return between(paid, arrived) <= MATCHES_WITHIN;
  }

  public static List<Integer> matchingDaysBefore() {
    return reach(-1);
  }

  public static List<Integer> matchingDaysAfter() {
    return reach(1);
  }

  private static List<Integer> reach(int step) {
    return Arrays.stream(DayOfWeek.values()).map(day -> reach(day, step)).toList();
  }

  private static int reach(DayOfWeek day, int step) {
    LocalDate from = LocalDate.EPOCH.with(TemporalAdjusters.next(day));
    int days = 0;
    while (match(from, from.plusDays((long) step * (days + 1)))) {
      days++;
    }
    return days;
  }

  public static LocalDate lastLate(LocalDate today) {
    LocalDate paid = today;
    while (!isLate(paid, today)) {
      paid = paid.minusDays(1);
    }
    return paid;
  }

  public static boolean isLate(LocalDate paid, LocalDate today) {
    return today.isAfter(paid) && between(paid, today) > LATE_AFTER;
  }
}
