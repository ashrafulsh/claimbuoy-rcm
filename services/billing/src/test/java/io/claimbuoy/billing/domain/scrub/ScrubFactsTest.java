package io.claimbuoy.billing.domain.scrub;

import static io.claimbuoy.billing.domain.scrub.Subjects.covered;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.ChargeNote.Pair;
import io.claimbuoy.billing.domain.ChargeNote.UnitLimit;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.billing.domain.PayerRule.FilingUnit;
import io.claimbuoy.billing.domain.scrub.ScrubFacts.Filing;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ScrubFactsTest {

  private static final LocalDate DAY = LocalDate.of(2027, 1, 4);
  private static final Instant NIGHT = Instant.parse("2027-01-15T03:00:00Z");
  private static final LocalDate BORN = LocalDate.of(1980, 1, 5);
  private static final Charges CHARGES =
      charges(
          List.of("ZZD01", "ZZD77"),
          line("ZZ101", 3, List.of("Z1"), List.of(2, 1)),
          line("ZZ102", 1, List.of(), List.of()),
          line("ZZ301", 2, List.of(), List.of(1)),
          line("ZZ302", 1, List.of(), List.of(1)),
          line("ZZ303", 1, List.of(), List.of(1)),
          line("ZZ304", 1, List.of(), List.of(1)),
          line("ZZ999", 1, List.of(), List.of(1)));

  @Test
  void everyFieldHoldsWhatTheVisitSays() {
    ScrubSubject subject = facts(BORN, new Filing(FilingUnit.DAY, 20)).subject(NIGHT);
    Seen whole = new Seen(subject, null, null);

    assertThat(read(Field.In.CLAIM, whole))
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("payer.id", "ZZPAY01"),
                Map.entry("payer.kind", "COMMERCIAL"),
                Map.entry("practice.code", "QFP"),
                Map.entry("provider.npi", "1999999984"),
                Map.entry("provider.taxonomy", "207Q00000X"),
                Map.entry("patient.age", 46L),
                Map.entry("patient.hasBirthDate", true),
                Map.entry("patient.hasAddress", true),
                Map.entry("coverage.order", 1L),
                Map.entry("coverage.relationship", "SELF"),
                Map.entry("coverage.eligibilityDays", 3L),
                Map.entry("encounter.date", DAY),
                Map.entry("encounter.place", "11"),
                Map.entry("encounter.daysSince", 10L),
                Map.entry("claim.frequency", "1"),
                Map.entry("claim.filingEnds", LocalDate.of(2027, 1, 24)),
                Map.entry("claim.filingDaysLeft", 10L)));
    assertThat(subject.diagnoses().stream().map(one -> read(Field.In.DIAGNOSES, whole.with(one))))
        .containsExactly(
            Map.of("diagnosis.no", 1L, "diagnosis.code", "ZZD01", "diagnosis.valid", true),
            Map.of("diagnosis.no", 2L, "diagnosis.code", "ZZD77", "diagnosis.valid", false));
    assertThat(read(Field.In.LINES, whole.with(subject.lines().getFirst())))
        .containsExactlyInAnyOrderEntriesOf(
            Map.ofEntries(
                Map.entry("line.no", 1L),
                Map.entry("line.code", "ZZ101"),
                Map.entry("line.valid", true),
                Map.entry("line.modifiers", List.of("Z1")),
                Map.entry("line.units", 3L),
                Map.entry("line.charge", 15_000L),
                Map.entry("line.pointers", List.of(2L, 1L)),
                Map.entry("line.auth", "NOT_NEEDED"),
                Map.entry("line.unitLimit", 2L),
                Map.entry("line.unitsOver", true),
                Map.entry("line.modifierEnough", false),
                Map.entry("line.duplicate", false)));
  }

  @Test
  void whatStandsOutAboutALineComesFromTheOtherLists() {
    List<ScrubSubject.Line> lines = facts(BORN, null).subject(NIGHT).lines();

    assertThat(lines)
        .extracting(ScrubSubject.Line::auth)
        .containsExactly(
            AuthNeed.Result.NOT_NEEDED,
            AuthNeed.Result.NOT_NEEDED,
            AuthNeed.Result.NOT_ENOUGH_UNITS,
            AuthNeed.Result.EXPIRED,
            AuthNeed.Result.MISSING,
            AuthNeed.Result.COVERED,
            AuthNeed.Result.NOT_NEEDED);
    assertThat(lines)
        .extracting(ScrubSubject.Line::authLeft)
        .containsExactly(null, null, 1, null, null, null, null);
    assertThat(lines)
        .extracting(ScrubSubject.Line::isValid)
        .containsExactly(true, true, true, true, true, true, false);
    assertThat(lines)
        .extracting(ScrubSubject.Line::isDuplicate)
        .containsExactly(false, true, false, false, false, false, false);
    assertThat(lines)
        .extracting(ScrubSubject.Line::unitLimit)
        .containsExactly(2, 1, null, null, null, null, null);
    assertThat(lines.get(1).pairWith()).isEqualTo("ZZ101");
    assertThat(lines.get(1).isModifierEnough()).isTrue();
    assertThat(lines.get(1).isOverUnits()).isFalse();
  }

  @Test
  void theDayIsTheOneOfThePractice() {
    ScrubFacts facts = facts(BORN, null);

    assertThat(facts.today(NIGHT)).isEqualTo(LocalDate.of(2027, 1, 14));
    assertThat(facts.subject(NIGHT).times().filingEnds()).isNull();
    assertThat(facts.subject(NIGHT).times().filingDaysLeft()).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"2027-01-04", "2026-01-05", "2025-01-04"})
  void theAgeIsTheOneOnTheDayOfTheVisit(String born) {
    LocalDate birth = LocalDate.parse(born);
    int age = birth.getYear() == 2025 ? 2 : 0;

    assertThat(facts(birth, null).subject(NIGHT).patient())
        .isEqualTo(new ScrubSubject.Person(age, true, true));
  }

  @Test
  void aBirthDateAfterTheVisitGivesNoAge() {
    assertThat(facts(DAY.plusDays(1), null).subject(NIGHT).patient().age()).isNull();
    assertThat(facts(null, null).subject(NIGHT).patient())
        .isEqualTo(new ScrubSubject.Person(null, false, true));
  }

  @Test
  void anyChangeOfTheChargesIsOtherContent() {
    WantedLine line = line("ZZ101", 1, List.of("Z1"), List.of(1));
    List<Charges> all =
        List.of(
            charges(List.of("ZZD01"), line),
            charges(List.of("ZZD02"), line),
            charges(List.of("ZZD01", "ZZD02"), line),
            charges(List.of("ZZD01"), line, line),
            charges(List.of("ZZD01"), line("ZZ102", 1, List.of("Z1"), List.of(1))),
            charges(List.of("ZZD01"), line("ZZ101", 2, List.of("Z1"), List.of(1))),
            charges(List.of("ZZD01"), line("ZZ101", 1, List.of("Z2"), List.of(1))),
            charges(List.of("ZZD01"), line("ZZ101", 1, List.of("Z1"), List.of())));

    assertThat(all.stream().map(one -> facts(one, BORN, null).subject(NIGHT).contentHash()))
        .doesNotHaveDuplicates();
  }

  private static Map<String, Object> read(Field.In where, Seen scope) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (Field field : Field.values()) {
      Object value = field.where() == where ? field.read(scope) : null;
      if (value != null) {
        values.put(field.text(), value);
      }
    }
    return values;
  }

  private static Charges charges(List<String> diagnoses, WantedLine... lines) {
    return new Charges(DAY, "11", diagnoses, List.of(lines));
  }

  private static WantedLine line(
      String code, int units, List<String> modifiers, List<Integer> pointers) {
    return new WantedLine(code, modifiers, units, 15_000L, pointers);
  }

  private static ScrubFacts facts(LocalDate born, Filing filing) {
    return facts(CHARGES, born, filing);
  }

  private static ScrubFacts facts(Charges charges, LocalDate born, Filing filing) {
    return new ScrubFacts(
        UUID.randomUUID(),
        UUID.randomUUID(),
        State.FINALIZED,
        "QFP",
        ZoneId.of("America/Chicago"),
        "1999999984",
        "207Q00000X",
        born,
        true,
        covered("ZZPAY01"),
        filing,
        charges,
        new ChargeNote.Known(
            Set.of("ZZ101", "ZZ102", "ZZ301", "ZZ302", "ZZ303", "ZZ304"),
            Set.of("ZZD01", "ZZD02"),
            List.of(new UnitLimit("ZZ101", 2, false), new UnitLimit("ZZ102", 1, false)),
            List.of(new Pair("ZZ101", "ZZ102", true)),
            List.of("ZZ30*"),
            List.of(
                granted("ZZ301", 3, 2, DAY),
                granted("ZZ302", 3, 0, DAY.minusDays(1)),
                granted("ZZ304", 1, 0, DAY))),
        Set.of(1));
  }

  private static AuthNeed.Granted granted(String code, int approved, int used, LocalDate last) {
    return new AuthNeed.Granted(
        UUID.randomUUID(), code, approved, used, new Days(DAY.minusDays(30), last));
  }
}
