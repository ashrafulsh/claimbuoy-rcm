package io.claimbuoy.billing.domain;

import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.pricing.CodeMatch;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public record ChargeNote(Kind kind, int place, String code, String other, Integer limit) {

  public enum Kind {
    CODE_NOT_VALID,
    DIAGNOSIS_NOT_VALID,
    NOTHING_CHARGED,
    TOO_MANY_UNITS,
    MODIFIER_NEEDED,
    NOT_TOGETHER,
    AUTHORIZATION_MISSING,
    AUTHORIZATION_EXPIRED,
    AUTHORIZATION_SHORT
  }

  public record UnitLimit(String code, int most, boolean isPerDay) {}

  public record Pair(String first, String second, boolean isModifierAllowed) {}

  public record Known(
      Set<String> services,
      Set<String> diagnoses,
      List<UnitLimit> limits,
      List<Pair> pairs,
      List<String> authorizedOnly,
      List<AuthNeed.Granted> granted) {

    public Known {
      services = Set.copyOf(services);
      diagnoses = Set.copyOf(diagnoses);
      limits = List.copyOf(limits);
      pairs = List.copyOf(pairs);
      authorizedOnly = List.copyOf(authorizedOnly);
      granted = List.copyOf(granted);
    }
  }

  public static List<ChargeNote> of(Charges charges, Known known) {
    List<ChargeNote> found = new ArrayList<>();
    for (int at = 0; at < charges.diagnoses().size(); at++) {
      String code = charges.diagnoses().get(at);
      if (!known.diagnoses().contains(code)) {
        found.add(new ChargeNote(Kind.DIAGNOSIS_NOT_VALID, at, code, null, null));
      }
    }
    List<WantedLine> lines = charges.lines();
    for (int at = 0; at < lines.size(); at++) {
      WantedLine line = lines.get(at);
      if (!known.services().contains(line.code())) {
        found.add(new ChargeNote(Kind.CODE_NOT_VALID, at, line.code(), null, null));
      }
      if (line.chargeCents() == 0) {
        found.add(new ChargeNote(Kind.NOTHING_CHARGED, at, line.code(), null, null));
      }
    }
    units(lines, known.limits(), found);
    pairs(lines, known.pairs(), found);
    authorizations(charges, known, found);
    return found;
  }

  private static void units(
      List<WantedLine> lines, List<UnitLimit> limits, List<ChargeNote> found) {
    Map<String, UnitLimit> byCode =
        limits.stream().collect(Collectors.toMap(UnitLimit::code, one -> one));
    Map<String, Integer> ofTheDay =
        lines.stream()
            .collect(
                Collectors.groupingBy(WantedLine::code, Collectors.summingInt(WantedLine::units)));
    for (int at = 0; at < lines.size(); at++) {
      WantedLine line = lines.get(at);
      UnitLimit limit = byCode.get(line.code());
      if (limit != null
          && (limit.isPerDay() ? ofTheDay.get(line.code()) : line.units()) > limit.most()) {
        found.add(new ChargeNote(Kind.TOO_MANY_UNITS, at, line.code(), null, limit.most()));
      }
    }
  }

  private static void pairs(List<WantedLine> lines, List<Pair> pairs, List<ChargeNote> found) {
    Set<String> codes = lines.stream().map(WantedLine::code).collect(Collectors.toSet());
    for (Pair pair : pairs) {
      if (!codes.contains(pair.first())) {
        continue;
      }
      IntStream.range(0, lines.size())
          .filter(at -> lines.get(at).code().equals(pair.second()))
          .filter(at -> !pair.isModifierAllowed() || lines.get(at).modifiers().isEmpty())
          .forEach(
              at ->
                  found.add(
                      new ChargeNote(
                          pair.isModifierAllowed() ? Kind.MODIFIER_NEEDED : Kind.NOT_TOGETHER,
                          at,
                          pair.second(),
                          pair.first(),
                          null)));
    }
  }

  private static void authorizations(Charges charges, Known known, List<ChargeNote> found) {
    if (known.authorizedOnly().isEmpty()) {
      return;
    }
    CodeMatch needed = new CodeMatch(known.authorizedOnly());
    List<WantedLine> lines = charges.lines();
    Set<String> codes =
        lines.stream()
            .map(WantedLine::code)
            .filter(needed::covers)
            .collect(Collectors.toCollection(TreeSet::new));
    for (String code : codes) {
      List<Integer> places =
          IntStream.range(0, lines.size())
              .filter(at -> lines.get(at).code().equals(code))
              .boxed()
              .toList();
      AuthTaking taking =
          AuthTaking.of(
              charges.serviceDate(),
              places.stream()
                  .map(at -> new AuthTaking.Wanted(code, lines.get(at).units()))
                  .toList(),
              known.granted().stream()
                  .filter(one -> one.code().equals(code))
                  .map(
                      one ->
                          new AuthTaking.Open(one.authorization(), code, one.left(), one.valid()))
                  .toList());
      for (int at = 0; at < places.size(); at++) {
        if (taking.ofLines().get(at) == null) {
          found.add(uncovered(charges, known, places.get(at)));
        }
      }
    }
  }

  private static ChargeNote uncovered(Charges charges, Known known, int at) {
    WantedLine line = charges.lines().get(at);
    AuthNeed need =
        AuthNeed.of(
            known.authorizedOnly(),
            known.granted(),
            line.code(),
            charges.serviceDate(),
            line.units());
    Kind kind =
        switch (need.result()) {
          case MISSING -> Kind.AUTHORIZATION_MISSING;
          case EXPIRED -> Kind.AUTHORIZATION_EXPIRED;
          case COVERED, NOT_ENOUGH_UNITS, NOT_NEEDED -> Kind.AUTHORIZATION_SHORT;
        };
    return new ChargeNote(kind, at, line.code(), null, need.unitsLeft());
  }
}
