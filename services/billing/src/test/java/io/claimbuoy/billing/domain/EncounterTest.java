package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.Fault;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class EncounterTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
  private static final WantedLine LINE = line(1, 15_000L, List.of(), List.of(1));

  @Test
  void aCompleteVisitHasNoFault() {
    assertThat(finalFaults(TODAY, List.of("ZZD01"), List.of(LINE))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"0, false", "1, true", "12, true", "13, false"})
  void aVisitHasOneToTwelveDiagnoses(int count, boolean right) {
    List<String> diagnoses = IntStream.range(0, count).mapToObj(at -> "ZZD" + at).toList();

    assertThat(finalFaults(TODAY, diagnoses, List.of(LINE)).contains("#/diagnoses"))
        .isEqualTo(!right);
  }

  @ParameterizedTest
  @CsvSource({"0, false", "1, true", "50, true", "51, false"})
  void aVisitHasOneToFiftyLines(int count, boolean right) {
    assertThat(finalFaults(TODAY, List.of("ZZD01"), Collections.nCopies(count, LINE)).isEmpty())
        .isEqualTo(right);
  }

  @ParameterizedTest
  @CsvSource({"2026-12-26, false", "2026-12-25, true", "2023-12-25, true", "2023-12-24, false"})
  void theDayOfServiceIsNotAheadAndNotOlderThanThreeYears(LocalDate day, boolean right) {
    assertThat(finalFaults(day, List.of("ZZD01"), List.of(LINE)).isEmpty()).isEqualTo(right);
  }

  @ParameterizedTest
  @CsvSource({"0, false", "1, true", "9999, true", "10000, false"})
  void unitsHaveABorder(int units, boolean right) {
    assertThat(faultsOf(line(units, 0L, List.of(), List.of(1))).isEmpty()).isEqualTo(right);
  }

  @ParameterizedTest
  @CsvSource({"-1, false", "0, true", "9999999999, true", "10000000000, false"})
  void theChargeHasABorder(long cents, boolean right) {
    assertThat(faultsOf(line(1, cents, List.of(), List.of(1))).isEmpty()).isEqualTo(right);
  }

  @Test
  void fourModifiersWithoutRepeatsAreAllowed() {
    assertThat(faultsOf(line(1, 1L, List.of("25", "59", "LT", "RT"), List.of(1)))).isEmpty();
    assertThat(faultsOf(line(1, 1L, List.of("25", "59", "LT", "RT", "TC"), List.of(1))))
        .containsExactly("#/lines/0/modifiers");
    assertThat(faultsOf(line(1, 1L, List.of("25", "25"), List.of(1))))
        .containsExactly("#/lines/0/modifiers");
    assertThat(faultsOf(line(1, 1L, List.of("2"), List.of(1))))
        .containsExactly("#/lines/0/modifiers");
  }

  @Test
  void aLinePointsToOneToFourDiagnosesThatExist() {
    assertThat(faultsOf(line(1, 1L, List.of(), List.of()))).containsExactly("#/lines/0/pointers");
    assertThat(faultsOf(line(1, 1L, List.of(), List.of(2)))).containsExactly("#/lines/0/pointers");
    assertThat(faultsOf(line(1, 1L, List.of(), List.of(0)))).containsExactly("#/lines/0/pointers");
    assertThat(faultsOf(line(1, 1L, List.of(), List.of(1, 1))))
        .containsExactly("#/lines/0/pointers");
    List<String> five = List.of("ZZD1", "ZZD2", "ZZD3", "ZZD4", "ZZD5");
    assertThat(finalFaults(TODAY, five, List.of(line(1, 1L, List.of(), List.of(4, 3, 2, 1)))))
        .isEmpty();
    assertThat(finalFaults(TODAY, five, List.of(line(1, 1L, List.of(), List.of(1, 2, 3, 4, 5)))))
        .containsExactly("#/lines/0/pointers");
  }

  @Test
  void anOpenVisitMayBeUnfinishedButNotWrong() {
    Charges unfinished =
        new Charges(TODAY, "11", List.of(), List.of(line(1, 1L, List.of(), List.of())));
    Charges wrong =
        new Charges(
            TODAY, "1", List.of("ZZD01", "ZZD01"), List.of(line(0, 1L, List.of(), List.of(3))));

    assertThat(unfinished.faults()).isEmpty();
    assertThat(wrong.faults())
        .extracting(Fault::pointer)
        .containsExactly(
            "#/placeOfService", "#/diagnoses/1", "#/lines/0/units", "#/lines/0/pointers");
  }

  @Test
  void theSumOfAllLinesIsExact() {
    Charges full =
        new Charges(
            TODAY,
            "11",
            List.of("ZZD01"),
            Collections.nCopies(50, line(9_999, 9_999_999_999L, List.of(), List.of(1))));

    assertThat(full.cents()).isEqualTo(499_999_999_950L);
  }

  @Test
  void onlyAnOpenVisitChanges() {
    assertThat(State.OPEN.canBecome(State.FINALIZED)).isTrue();
    assertThat(State.OPEN.canBecome(State.VOIDED)).isFalse();
    assertThat(State.FINALIZED.canBecome(State.VOIDED)).isTrue();
    assertThat(State.FINALIZED.canBecome(State.OPEN)).isFalse();
    assertThat(State.VOIDED.canBecome(State.OPEN)).isFalse();
    assertThat(State.VOIDED.canBecome(State.FINALIZED)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"America/Los_Angeles", "America/Chicago", "Pacific/Auckland"})
  void onePersonVoidsUntilMidnightInTheZoneOfThePractice(String name) {
    ZoneId zone = ZoneId.of(name);
    Instant midnight = TODAY.plusDays(1).atStartOfDay(zone).toInstant();
    Instant finalized = TODAY.atTime(9, 0).atZone(zone).toInstant();

    assertThat(Encounter.isVoidedByOne(finalized, midnight.minusSeconds(1), zone)).isTrue();
    assertThat(Encounter.isVoidedByOne(finalized, midnight, zone)).isFalse();
  }

  private static List<String> faultsOf(WantedLine line) {
    return finalFaults(TODAY, List.of("ZZD01"), List.of(line));
  }

  private static List<String> finalFaults(
      LocalDate day, List<String> diagnoses, List<WantedLine> lines) {
    return new Charges(day, "11", diagnoses, lines)
        .finalFaults(TODAY).stream().map(Fault::pointer).toList();
  }

  private static WantedLine line(
      Integer units, Long cents, List<String> modifiers, List<Integer> pointers) {
    return new WantedLine("ZZ101", modifiers, units, cents, pointers);
  }
}
