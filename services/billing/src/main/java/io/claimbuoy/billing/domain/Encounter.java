package io.claimbuoy.billing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

public record Encounter(
    UUID id,
    UUID practiceId,
    UUID patientId,
    UUID providerId,
    Charges charges,
    List<KeptLine> lines,
    UUID coverageId,
    boolean isSelfPay,
    State state,
    UUID parentId,
    String externalRef,
    Instant finalizedAt,
    Voiding voiding,
    int version) {

  public static final int MOST_DIAGNOSES = 12;
  public static final int MOST_LINES = 50;
  public static final int MOST_POINTERS = 4;

  private static final int MOST_MODIFIERS = 4;
  private static final int MOST_UNITS = 9_999;
  private static final long MOST_CENTS = 9_999_999_999L;
  private static final int YEARS_BACK = 3;
  private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9.-]{0,19}");
  private static final Pattern PAIR = Pattern.compile("[A-Z0-9]{2}");

  public enum State {
    OPEN,
    FINALIZED,
    VOIDED;

    public boolean canBecome(State next) {
      return this == OPEN && next == FINALIZED || this == FINALIZED && next == VOIDED;
    }
  }

  public record KeptLine(UUID id, Long listedCents, UUID authorizationLine) {

    public boolean isPriceChanged(long chargeCents) {
      return listedCents != null && listedCents != chargeCents;
    }
  }

  public Encounter {
    lines = List.copyOf(lines);
  }

  public static boolean isInCalendar(LocalDate day) {
    return day.getYear() >= 1900 && day.getYear() < 2200;
  }

  public long pricesChanged() {
    return IntStream.range(0, lines.size())
        .filter(at -> lines.get(at).isPriceChanged(charges.lines().get(at).chargeCents()))
        .count();
  }

  public record Voiding(String reason, UUID requestedBy, UUID approvedBy) {}

  public record Fault(String pointer, String detail) {}

  public record WantedLine(
      String code,
      List<String> modifiers,
      Integer units,
      Long chargeCents,
      List<Integer> pointers) {

    public WantedLine {
      modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
      pointers = pointers == null ? List.of() : List.copyOf(pointers);
    }

    private void check(String at, int diagnoses, List<Fault> found) {
      unless(isCode(code), at + "/code", "Write a code such as ZZ101.", found);
      unless(
          modifiers.size() <= MOST_MODIFIERS
              && areDifferent(modifiers)
              && modifiers.stream().allMatch(one -> PAIR.matcher(one).matches()),
          at + "/modifiers",
          "Write up to 4 different modifiers of 2 capital letters or digits.",
          found);
      unless(
          units != null && units >= 1 && units <= MOST_UNITS,
          at + "/units",
          "Write a whole number from 1 to 9999.",
          found);
      unless(
          chargeCents != null && chargeCents >= 0 && chargeCents <= MOST_CENTS,
          at + "/chargeCents",
          "Write an amount from 0 to 99999999.99.",
          found);
      unless(
          pointers.size() <= MOST_POINTERS
              && areDifferent(pointers)
              && pointers.stream().allMatch(one -> one >= 1 && one <= diagnoses),
          at + "/pointers",
          "Point to up to 4 different diagnoses of this visit.",
          found);
    }
  }

  public record Charges(
      LocalDate serviceDate, String place, List<String> diagnoses, List<WantedLine> lines) {

    public Charges {
      diagnoses = List.copyOf(diagnoses);
      lines = List.copyOf(lines);
    }

    public List<Fault> faults() {
      List<Fault> found = new ArrayList<>();
      unless(
          serviceDate != null && isInCalendar(serviceDate),
          "#/serviceDate",
          "Choose the date of service.",
          found);
      unless(
          place != null && PAIR.matcher(place).matches(),
          "#/placeOfService",
          "Write the 2 signs of the place of service.",
          found);
      unless(diagnoses.size() <= MOST_DIAGNOSES, "#/diagnoses", "Write up to 12 diagnoses.", found);
      unless(lines.size() <= MOST_LINES, "#/lines", "Write up to 50 lines.", found);
      if (!found.isEmpty() && (diagnoses.size() > MOST_DIAGNOSES || lines.size() > MOST_LINES)) {
        return found;
      }
      Set<String> seen = new HashSet<>();
      for (int at = 0; at < diagnoses.size(); at++) {
        String code = diagnoses.get(at);
        unless(isCode(code), "#/diagnoses/" + at, "Write a code such as ZZD01.", found);
        unless(seen.add(code), "#/diagnoses/" + at, "This diagnosis is there already.", found);
      }
      for (int at = 0; at < lines.size(); at++) {
        lines.get(at).check("#/lines/" + at, diagnoses.size(), found);
      }
      return found;
    }

    public List<Fault> finalFaults(LocalDate today) {
      List<Fault> found = faults();
      if (serviceDate != null) {
        unless(
            !serviceDate.isAfter(today),
            "#/serviceDate",
            "The date of service is in the future.",
            found);
        unless(
            !serviceDate.isBefore(today.minusYears(YEARS_BACK)),
            "#/serviceDate",
            "The date of service is more than 3 years ago.",
            found);
      }
      unless(!diagnoses.isEmpty(), "#/diagnoses", "Write at least one diagnosis.", found);
      unless(!lines.isEmpty(), "#/lines", "Write at least one line.", found);
      for (int at = 0; at < lines.size(); at++) {
        unless(
            !lines.get(at).pointers().isEmpty(),
            "#/lines/" + at + "/pointers",
            "Point to at least one diagnosis.",
            found);
      }
      return found;
    }

    public long cents() {
      return lines.stream().mapToLong(WantedLine::chargeCents).reduce(0, Math::addExact);
    }
  }

  public static boolean isVoidedByOne(Instant finalizedAt, Instant now, ZoneId zone) {
    return LocalDate.ofInstant(finalizedAt, zone).equals(LocalDate.ofInstant(now, zone));
  }

  private static boolean isCode(String code) {
    return code != null && CODE.matcher(code).matches();
  }

  private static boolean areDifferent(List<?> all) {
    return new HashSet<>(all).size() == all.size();
  }

  private static void unless(boolean right, String pointer, String detail, List<Fault> found) {
    if (!right) {
      found.add(new Fault(pointer, detail));
    }
  }
}
