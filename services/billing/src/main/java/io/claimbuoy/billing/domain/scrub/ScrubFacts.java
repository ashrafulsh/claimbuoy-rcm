package io.claimbuoy.billing.domain.scrub;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.CoveredBy;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Diagnosis;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Line;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Person;
import io.claimbuoy.billing.domain.scrub.ScrubSubject.Times;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public record ScrubFacts(
    UUID encounter,
    UUID practiceId,
    State state,
    String practice,
    ZoneId zone,
    String providerNpi,
    String taxonomy,
    LocalDate birthDate,
    boolean hasAddress,
    CoveredBy payer,
    Filing filing,
    Charges charges,
    ChargeNote.Known known,
    Set<Integer> duplicates) {

  private static final String ORIGINAL = "1";

  public record Filing(PayerRule.FilingUnit unit, int value) {}

  public ScrubFacts {
    duplicates = Set.copyOf(duplicates);
  }

  public LocalDate today(Instant now) {
    return LocalDate.ofInstant(now, zone);
  }

  public ScrubSubject subject(Instant now) {
    LocalDate day = charges.serviceDate();
    LocalDate today = today(now);
    LocalDate ends = filing == null ? null : filing.unit().last(day, filing.value());
    List<ChargeNote> notes = ChargeNote.of(charges, known);
    return new ScrubSubject(
        payer,
        practice,
        providerNpi,
        taxonomy,
        new Person(
            birthDate == null || birthDate.isAfter(day)
                ? null
                : Period.between(birthDate, day).getYears(),
            birthDate != null,
            hasAddress),
        day,
        charges.place(),
        diagnoses(),
        IntStream.range(0, charges.lines().size()).mapToObj(at -> line(at, notes)).toList(),
        new Times(
            Math.toIntExact(ChronoUnit.DAYS.between(day, today)),
            ends,
            ends == null ? null : Math.toIntExact(ChronoUnit.DAYS.between(today, ends))),
        ORIGINAL);
  }

  private List<Diagnosis> diagnoses() {
    return IntStream.range(0, charges.diagnoses().size())
        .mapToObj(
            at ->
                new Diagnosis(
                    at + 1,
                    charges.diagnoses().get(at),
                    known.diagnoses().contains(charges.diagnoses().get(at))))
        .toList();
  }

  private Line line(int at, List<ChargeNote> all) {
    WantedLine line = charges.lines().get(at);
    Map<ChargeNote.Kind, ChargeNote> notes =
        all.stream()
            .filter(note -> note.kind() != ChargeNote.Kind.DIAGNOSIS_NOT_VALID)
            .filter(note -> note.place() == at)
            .collect(Collectors.toMap(ChargeNote::kind, one -> one, (first, next) -> first));
    ChargeNote pair =
        notes.getOrDefault(
            ChargeNote.Kind.NOT_TOGETHER, notes.get(ChargeNote.Kind.MODIFIER_NEEDED));
    ChargeNote units = notes.get(ChargeNote.Kind.TOO_MANY_UNITS);
    AuthNeed.Result auth = auth(line.code(), notes.keySet());
    return new Line(
        at + 1,
        line.code(),
        !notes.containsKey(ChargeNote.Kind.CODE_NOT_VALID),
        line.modifiers(),
        line.units(),
        line.chargeCents(),
        line.pointers(),
        auth,
        auth == AuthNeed.Result.NOT_ENOUGH_UNITS
            ? notes.get(ChargeNote.Kind.AUTHORIZATION_SHORT).limit()
            : null,
        units == null ? limit(line.code()) : units.limit(),
        units != null,
        pair == null ? null : pair.other(),
        pair != null && pair.kind() == ChargeNote.Kind.MODIFIER_NEEDED,
        duplicates.contains(at));
  }

  private AuthNeed.Result auth(String code, Set<ChargeNote.Kind> notes) {
    if (notes.contains(ChargeNote.Kind.AUTHORIZATION_MISSING)) {
      return AuthNeed.Result.MISSING;
    }
    if (notes.contains(ChargeNote.Kind.AUTHORIZATION_EXPIRED)) {
      return AuthNeed.Result.EXPIRED;
    }
    if (notes.contains(ChargeNote.Kind.AUTHORIZATION_SHORT)) {
      return AuthNeed.Result.NOT_ENOUGH_UNITS;
    }
    return AuthNeed.of(known.authorizedOnly(), List.of(), code, charges.serviceDate(), 1).result()
            == AuthNeed.Result.NOT_NEEDED
        ? AuthNeed.Result.NOT_NEEDED
        : AuthNeed.Result.COVERED;
  }

  private Integer limit(String code) {
    return known.limits().stream()
        .filter(one -> one.code().equals(code))
        .map(ChargeNote.UnitLimit::most)
        .findFirst()
        .orElse(null);
  }
}
