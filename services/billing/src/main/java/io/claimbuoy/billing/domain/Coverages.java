package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public record Coverages(List<Coverage> all) {

  public Coverages {
    all = List.copyOf(all);
  }

  public List<Coverage> on(LocalDate day) {
    return all.stream()
        .filter(coverage -> coverage.covers(day))
        .sorted(Comparator.comparingInt(coverage -> coverage.terms().order()))
        .toList();
  }

  public Optional<Coverage> primaryOn(LocalDate day) {
    return on(day).stream().filter(coverage -> coverage.terms().order() == 1).findFirst();
  }

  public Optional<LocalDate> firstDayWithoutAnEarlierOne() {
    return all.stream()
        .map(coverage -> coverage.terms().effective())
        .flatMap(
            days ->
                Stream.of(
                    days.first(), days.last() == null ? days.first() : days.last().plusDays(1)))
        .distinct()
        .sorted()
        .filter(this::skipsAnOrder)
        .findFirst();
  }

  public Optional<Coverage> firstByBirthday(LocalDate day) {
    List<Coverage> asChild =
        on(day).stream()
            .filter(coverage -> coverage.terms().relationship() == Coverage.Relationship.CHILD)
            .sorted(Comparator.comparing(Coverages::birthday))
            .toList();
    return asChild.size() < 2 || birthday(asChild.get(0)).equals(birthday(asChild.get(1)))
        ? Optional.empty()
        : Optional.of(asChild.getFirst());
  }

  private boolean skipsAnOrder(LocalDate day) {
    List<Coverage> valid = on(day);
    return !valid.isEmpty() && valid.getLast().terms().order() > valid.size();
  }

  private static MonthDay birthday(Coverage coverage) {
    return MonthDay.from(coverage.terms().subscriber().birthDate());
  }
}
