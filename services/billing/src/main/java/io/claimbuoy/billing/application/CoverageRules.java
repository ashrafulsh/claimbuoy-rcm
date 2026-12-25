package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Coverage.Subscriber;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.web.Faults;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class CoverageRules {

  public record Wanted(
      UUID payerId,
      Integer order,
      Relationship relationship,
      String memberId,
      Subscriber subscriber,
      LocalDate first,
      LocalDate last) {

    boolean isInTheWayOf(Wanted other) {
      return order != null
          && order.equals(other.order)
          && Days.areInOrder(first, last)
          && Days.areInOrder(other.first, other.last)
          && new Days(first, last).overlaps(new Days(other.first, other.last));
    }

    Coverage.Terms terms() {
      return new Coverage.Terms(
          payerId, order, relationship, memberId, subscriber, new Days(first, last));
    }
  }

  static final String NAME =
      "Write up to 60 letters. Spaces, dots, hyphens and apostrophes may be in it.";
  public static final String TAKEN =
      "Another coverage has this place in the order on some of these days.";
  static final String BIRTH_DATE = "Write a day from 1900 to today.";

  private static final Pattern NAME_FORM =
      Pattern.compile("\\p{L}[\\p{L}\\p{M} .'\\u2019-]{0,59}(?<! )");
  private static final Pattern MEMBER_ID = Pattern.compile("[A-Z0-9][A-Z0-9-]{1,29}");
  private static final int MOST_AT_ONCE = 3;

  private final PayerStore payers;
  private final Clock clock;

  public CoverageRules(PayerStore payers, Clock clock) {
    this.payers = payers;
    this.clock = clock;
  }

  static boolean isName(String name) {
    return name != null && NAME_FORM.matcher(name).matches();
  }

  boolean isBirthDate(LocalDate day) {
    return day != null && day.getYear() >= 1900 && !day.isAfter(LocalDate.now(clock));
  }

  Faults person(Faults faults, Patient.Name name, LocalDate birthDate, Patient.Sex sex, String at) {
    return faults
        .unless(isName(name.first()), at + "/firstName", NAME)
        .unless(isName(name.last()), at + "/lastName", NAME)
        .unless(isBirthDate(birthDate), at + "/birthDate", BIRTH_DATE)
        .unless(sex != null, at + "/sex", "Choose what the claim says.");
  }

  Faults memberId(Faults faults, String memberId, String pointer) {
    return faults.matches(
        memberId, MEMBER_ID, pointer, "Write 2 to 30 capital letters, digits or hyphens.");
  }

  Faults check(Faults faults, List<Wanted> coverages) {
    if (coverages.size() > MOST_AT_ONCE || coverages.stream().anyMatch(Objects::isNull)) {
      return faults.unless(false, "#/coverages", "Send up to 3 coverages.");
    }
    Set<UUID> known = payersOf(coverages);
    for (int at = 0; at < coverages.size(); at++) {
      check(faults, coverages.get(at), known, "#/coverages/" + at);
    }
    for (int at = 1; at < coverages.size(); at++) {
      Wanted later = coverages.get(at);
      faults.unless(
          coverages.subList(0, at).stream().noneMatch(later::isInTheWayOf),
          "#/coverages/" + at + "/order",
          TAKEN);
    }
    return faults;
  }

  Coverage.Terms checked(Wanted wanted, String at) {
    new Faults().unless(wanted != null, at, "Send the coverage.").raise();
    check(new Faults(), wanted, payersOf(List.of(wanted)), at).raise();
    return wanted.terms();
  }

  private Set<UUID> payersOf(List<Wanted> coverages) {
    return payers
        .names(
            coverages.stream()
                .map(Wanted::payerId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()))
        .keySet();
  }

  private Faults check(Faults faults, Wanted wanted, Set<UUID> known, String at) {
    Subscriber subscriber = wanted.subscriber();
    boolean isSelf = wanted.relationship() == Relationship.SELF;
    faults
        .unless(
            wanted.payerId() != null && known.contains(wanted.payerId()),
            at + "/payerId",
            "Choose a payer from the list.")
        .unless(
            wanted.order() != null && wanted.order() >= 1 && wanted.order() <= 3,
            at + "/order",
            "Choose first, second or third.")
        .unless(
            wanted.relationship() != null, at + "/relationship", "Choose who holds the insurance.");
    memberId(faults, wanted.memberId(), at + "/memberId")
        .days(wanted.first(), wanted.last(), at)
        .unless(
            wanted.relationship() == null || isSelf == (subscriber == null),
            at + "/subscriber",
            "Name the person who holds the insurance, and only when it is not the patient.");
    return isSelf || subscriber == null
        ? faults
        : person(
            faults,
            subscriber.name(),
            subscriber.birthDate(),
            subscriber.sex(),
            at + "/subscriber");
  }
}
