package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.claimbuoy.billing.domain.ChargeNote.Kind;
import io.claimbuoy.billing.domain.ChargeNote.Known;
import io.claimbuoy.billing.domain.ChargeNote.Pair;
import io.claimbuoy.billing.domain.ChargeNote.UnitLimit;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChargeNoteTest {

  private static final LocalDate DAY = LocalDate.of(2027, 1, 4);

  @Test
  void aVisitThatIsRightHasNoNotes() {
    assertThat(notes(known(List.of(), List.of(), List.of()), line("ZZ101", 1))).isEmpty();
  }

  @Test
  void codesThatAreNotValidAndAZeroChargeAreNamed() {
    Known nothing = new Known(Set.of(), Set.of(), List.of(), List.of(), List.of(), List.of());

    assertThat(notes(nothing, new WantedLine("ZZ101", List.of(), 1, 0L, List.of(1))))
        .containsExactly(
            new ChargeNote(Kind.DIAGNOSIS_NOT_VALID, 0, "ZZD01", null, null),
            new ChargeNote(Kind.CODE_NOT_VALID, 0, "ZZ101", null, null),
            new ChargeNote(Kind.NOTHING_CHARGED, 0, "ZZ101", null, null));
  }

  @Test
  void theLimitHoldsForALineOrForTheDay() {
    Known perLine = known(List.of(new UnitLimit("ZZ101", 2, false)), List.of(), List.of());
    Known perDay = known(List.of(new UnitLimit("ZZ101", 2, true)), List.of(), List.of());

    assertThat(notes(perLine, line("ZZ101", 2), line("ZZ101", 1))).isEmpty();
    assertThat(notes(perLine, line("ZZ101", 3)))
        .containsExactly(new ChargeNote(Kind.TOO_MANY_UNITS, 0, "ZZ101", null, 2));
    assertThat(notes(perDay, line("ZZ101", 2), line("ZZ101", 1)))
        .extracting(ChargeNote::place)
        .containsExactly(0, 1);
  }

  @Test
  void aPairNeedsAModifierOrIsNotAllowedAtAll() {
    Known allowed = known(List.of(), List.of(new Pair("ZZ101", "ZZ102", true)), List.of());
    Known never = known(List.of(), List.of(new Pair("ZZ101", "ZZ102", false)), List.of());
    WantedLine marked = new WantedLine("ZZ102", List.of("59"), 1, 100L, List.of(1));

    assertThat(notes(allowed, line("ZZ101", 1), line("ZZ102", 1)))
        .containsExactly(new ChargeNote(Kind.MODIFIER_NEEDED, 1, "ZZ102", "ZZ101", null));
    assertThat(notes(allowed, line("ZZ101", 1), marked)).isEmpty();
    assertThat(notes(allowed, line("ZZ102", 1))).isEmpty();
    assertThat(notes(never, line("ZZ101", 1), marked))
        .containsExactly(new ChargeNote(Kind.NOT_TOGETHER, 1, "ZZ102", "ZZ101", null));
  }

  @Test
  void theLinesOfAVisitShareTheUnitsOfAnAuthorization() {
    Known two = known(List.of(), List.of(), List.of(granted(2, DAY, DAY)));

    assertThat(notes(two, line("ZZ301", 1), line("ZZ301", 1))).isEmpty();
    assertThat(notes(two, line("ZZ301", 2), line("ZZ301", 1)))
        .extracting(ChargeNote::kind, ChargeNote::place)
        .containsExactly(tuple(Kind.AUTHORIZATION_SHORT, 1));
  }

  @Test
  void aMissingAndAnEndedAuthorizationAreToldApart() {
    Known none = known(List.of(), List.of(), List.of());
    Known ended =
        known(List.of(), List.of(), List.of(granted(2, DAY.minusDays(9), DAY.minusDays(1))));

    assertThat(notes(none, line("ZZ301", 1)))
        .extracting(ChargeNote::kind)
        .containsExactly(Kind.AUTHORIZATION_MISSING);
    assertThat(notes(ended, line("ZZ301", 1)))
        .extracting(ChargeNote::kind)
        .containsExactly(Kind.AUTHORIZATION_EXPIRED);
  }

  private static AuthNeed.Granted granted(int units, LocalDate first, LocalDate last) {
    return new AuthNeed.Granted(UUID.randomUUID(), "ZZ301", units, 0, new Days(first, last));
  }

  private static Known known(
      List<UnitLimit> limits, List<Pair> pairs, List<AuthNeed.Granted> granted) {
    return new Known(
        Set.of("ZZ101", "ZZ102", "ZZ301"),
        Set.of("ZZD01"),
        limits,
        pairs,
        List.of("ZZ3*"),
        granted);
  }

  private static WantedLine line(String code, int units) {
    return new WantedLine(code, List.of(), units, 100L, List.of(1));
  }

  private static List<ChargeNote> notes(Known known, WantedLine... lines) {
    return ChargeNote.of(new Charges(DAY, "11", List.of("ZZD01"), List.of(lines)), known);
  }
}
