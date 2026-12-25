package io.claimbuoy.billing.domain.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.pricing.Method.FeeSchedule;
import io.claimbuoy.billing.domain.pricing.Method.Flat;
import io.claimbuoy.billing.domain.pricing.Method.PercentOfCharge;
import io.claimbuoy.billing.domain.pricing.PriceStep.Kind;
import io.claimbuoy.billing.domain.pricing.PricedLine.NoPrice;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PricingTest {

  private static final UUID SCHEDULE = UUID.randomUUID();
  private static final List<Fee> FEES =
      List.of(
          fee("ZZ101", "", "", 100_00),
          fee("ZZ102", "", "", 33_33),
          fee("ZZ201", "", "", 90_00),
          fee("ZZ202", "", "", 80_00),
          fee("ZZ203", "", "", 60_00));

  @ParameterizedTest
  @CsvSource({
    "ZZ102, 3, 99999, 10999",
    "ZZ101, 2, 30000, 22000",
    "ZZ101, 2, 20000, 20000",
  })
  void theFeeTimesPercentTimesUnitsIsRoundedOnceAndNeverAboveTheCharge(
      String code, int units, long charge, long expected) {
    PriceTerms terms = terms(term(10, "*", new FeeSchedule(SCHEDULE, percent("110")), true, null));

    assertThat(price(terms, line(1, code, units, charge)).getFirst().expectedCents())
        .isEqualTo(expected);
  }

  @Test
  void aSecondProcedureIsReducedAndTheClaimAddsUp() {
    PriceTerms terms =
        terms(
            term(10, "ZZ1*", new FeeSchedule(SCHEDULE, percent("110")), true, "A"),
            term(20, "ZZ2*", new FeeSchedule(SCHEDULE, percent("100")), true, "A"));

    assertThat(expected(terms, line(1, "ZZ201", 1, 120_00), line(2, "ZZ101", 2, 300_00)))
        .containsExactly(45_00L, 220_00L);
  }

  @Test
  void roundingComesAfterTheReduction() {
    PriceTerms terms =
        terms(
            term(10, "ZZ101", new Flat(500_00), false, "A"),
            term(20, "ZZ102", new FeeSchedule(SCHEDULE, percent("110")), false, "A"));

    assertThat(expected(terms, line(1, "ZZ101", 1, 500_00), line(2, "ZZ102", 3, 500_00)))
        .containsExactly(500_00L, 54_99L);
  }

  @Test
  void highestIsFull() {
    assertThat(
            expected(
                together(), line(1, "ZZ203", 1, 0), line(2, "ZZ101", 1, 0), line(3, "ZZ202", 1, 0)))
        .containsExactly(30_00L, 100_00L, 40_00L);
  }

  @Test
  void aTieUsesTheLineNumber() {
    assertThat(expected(together(), line(2, "ZZ101", 1, 0), line(1, "ZZ101", 1, 0)))
        .containsExactly(50_00L, 100_00L);
  }

  @Test
  void otherGroupsAndLinesWithoutOneAreNotReduced() {
    PriceTerms terms =
        terms(
            term(10, "ZZ101", new Flat(100_00), false, "A"),
            term(20, "ZZ201", new Flat(90_00), false, "B"),
            term(30, "*", new Flat(80_00), false, null));

    assertThat(
            expected(
                terms,
                line(1, "ZZ101", 1, 0),
                line(2, "ZZ201", 1, 0),
                line(3, "ZZ301", 1, 0),
                line(4, "ZZ302", 1, 0)))
        .containsExactly(100_00L, 90_00L, 80_00L, 80_00L);
  }

  @Test
  void aThirdPercentHoldsForAllThatFollow() {
    PriceTerms terms =
        new PriceTerms(
            UUID.randomUUID(),
            "QFP-ZZPAY01",
            1,
            List.of(percent("100"), percent("50"), percent("25")),
            List.of(term(10, "*", new Flat(100_00), false, "A")));

    assertThat(
            expected(
                terms,
                line(1, "ZZ101", 1, 0),
                line(2, "ZZ101", 1, 0),
                line(3, "ZZ101", 1, 0),
                line(4, "ZZ101", 1, 0)))
        .containsExactly(100_00L, 50_00L, 25_00L, 25_00L);
  }

  @Test
  void firstPriorityWins() {
    PriceTerms terms =
        terms(
            term(20, "ZZ101", new Flat(7_00), false, null),
            term(10, "*", new PercentOfCharge(percent("62.5")), false, null));

    assertThat(expected(terms, line(1, "ZZ101", 4, 100_01))).containsExactly(62_51L);
  }

  @Test
  void aFlatAmountCountsPerUnit() {
    PriceTerms terms = terms(term(10, "*", new Flat(12_34), true, null));

    assertThat(expected(terms, line(1, "ZZ101", 3, 100_00), line(2, "ZZ101", 3, 37_01)))
        .containsExactly(37_02L, 37_01L);
  }

  @ParameterizedTest
  @CsvSource({"Z1, 11, 1", "Z1, 12, 2", "'', 11, 3", "'', 12, 4", "Z2 Z1, 12, 5"})
  void mostExactFeeWins(String modifiers, String place, long cents) {
    List<Fee> fees =
        List.of(
            fee("ZZ101", "", "", 4),
            fee("ZZ101", "", "11", 3),
            fee("ZZ101", "Z1", "", 2),
            fee("ZZ101", "Z2", "", 5),
            fee("ZZ101", "Z1", "11", 1));
    PriceLine line =
        new PriceLine(
            1,
            "ZZ101",
            modifiers.isEmpty() ? List.of() : List.of(modifiers.split(" ")),
            place,
            1,
            0);

    assertThat(Pricing.price(schedule(), fees, List.of(line)).getFirst().expectedCents())
        .isEqualTo(cents);
  }

  @Test
  void noContractIsNotZero() {
    assertThat(price(null, line(1, "ZZ101", 1, 100_00)))
        .containsExactly(new PricedLine(1, null, NoPrice.NO_CONTRACT, List.of()));
  }

  @Test
  void aCodeWithoutATermOrAFeeSaysSo() {
    PriceTerms terms =
        terms(term(10, "ZZ9*", new FeeSchedule(SCHEDULE, percent("100")), false, "A"));

    assertThat(price(terms, line(1, "ZZ101", 1, 0), line(2, "ZZ901", 1, 0)))
        .extracting(PricedLine::expectedCents, PricedLine::reason)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(null, NoPrice.NO_TERM),
            org.assertj.core.groups.Tuple.tuple(null, NoPrice.NO_FEE));
  }

  @Test
  void theStepsTellTheWholeSum() {
    PriceTerms terms = terms(term(10, "*", new FeeSchedule(SCHEDULE, percent("110")), true, "A"));

    assertThat(price(terms, line(1, "ZZ101", 2, 300_00)).getFirst().steps())
        .containsExactly(
            new PriceStep(
                Kind.CONTRACT, List.of("QFP-ZZPAY01", "2", terms.contract().toString()), null),
            new PriceStep(
                Kind.TERM, List.of("10", "FEE_SCHEDULE", "110", SCHEDULE.toString()), null),
            new PriceStep(Kind.FEE, List.of("ZZ101", "", ""), "100.00"),
            new PriceStep(Kind.BASE, List.of("100", "1.1", "2"), "220"),
            new PriceStep(Kind.REDUCTION, List.of("220", "1", "1"), "220"),
            new PriceStep(Kind.ROUNDED, List.of("220"), "220.00"),
            new PriceStep(Kind.CHARGE, List.of("300.00", "220.00"), "220.00"));
  }

  @ParameterizedTest
  @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
  void rulesHoldForAnyClaim(long seed) {
    Random random = new Random(seed);
    List<PriceLine> lines =
        IntStream.rangeClosed(1, 60)
            .mapToObj(
                number ->
                    line(
                        number,
                        "ZZ" + (random.nextInt(2) == 0 ? "101" : "20" + (1 + random.nextInt(3))),
                        1 + random.nextInt(9_999),
                        random.nextLong(PriceLine.MOST_CENTS)))
            .toList();
    PriceTerms terms =
        terms(
            term(
                10,
                "ZZ1*",
                new FeeSchedule(
                    SCHEDULE, new BigDecimal(random.nextInt(2_500_000)).movePointLeft(4)),
                true,
                "A"),
            term(
                20,
                "ZZ2*",
                new PercentOfCharge(new BigDecimal(random.nextInt(1_000_000)).movePointLeft(4)),
                true,
                "A"));
    List<PriceLine> mixed = new ArrayList<>(lines);
    Collections.shuffle(mixed, random);

    List<PricedLine> priced = Pricing.price(terms, FEES, lines);

    assertThat(Pricing.price(terms, FEES, mixed))
        .as("seed %d", seed)
        .containsExactlyInAnyOrderElementsOf(priced);
    for (int at = 0; at < lines.size(); at++) {
      PricedLine line = priced.get(at);
      assertThat(line.expectedCents()).isBetween(0L, lines.get(at).chargeCents());
      assertThat(againFrom(line.steps())).isEqualTo(line.expectedCents());
    }
  }

  private static long againFrom(List<PriceStep> steps) {
    BigDecimal value = null;
    for (PriceStep step : steps) {
      value =
          switch (step.kind()) {
            case CONTRACT, TERM -> value;
            case FEE -> new BigDecimal(step.result());
            case BASE -> product(step.inputs());
            case REDUCTION -> {
              assertThat(new BigDecimal(step.inputs().getFirst())).isEqualByComparingTo(value);
              yield product(step.inputs().subList(0, 2));
            }
            case ROUNDED -> value.setScale(2, RoundingMode.HALF_UP);
            case CHARGE -> value.min(new BigDecimal(step.inputs().getFirst()));
          };
      if (step.result() != null) {
        assertThat(new BigDecimal(step.result())).isEqualByComparingTo(value);
      }
    }
    return value.movePointRight(2).longValueExact();
  }

  private static BigDecimal product(List<String> factors) {
    return factors.stream().map(BigDecimal::new).reduce(BigDecimal.ONE, BigDecimal::multiply);
  }

  private static List<Long> expected(PriceTerms terms, PriceLine... lines) {
    return price(terms, lines).stream().map(PricedLine::expectedCents).toList();
  }

  private static List<PricedLine> price(PriceTerms terms, PriceLine... lines) {
    return Pricing.price(terms, FEES, List.of(lines));
  }

  private static PriceTerms together() {
    return terms(term(10, "*", new FeeSchedule(SCHEDULE, percent("100")), false, "A"));
  }

  private static PriceTerms schedule() {
    return terms(term(10, "*", new FeeSchedule(SCHEDULE, percent("100")), false, null));
  }

  private static PriceTerms terms(Term... terms) {
    return new PriceTerms(
        UUID.randomUUID(),
        "QFP-ZZPAY01",
        2,
        List.of(percent("100"), percent("50")),
        List.of(terms).stream()
            .sorted(Comparator.comparingInt(Term::priority).reversed())
            .toList());
  }

  private static Term term(int priority, String mask, Method method, boolean lesser, String group) {
    return new Term(priority, new CodeMatch(List.of(mask)), method, lesser, group);
  }

  private static PriceLine line(int number, String code, int units, long charge) {
    return new PriceLine(number, code, List.of(), "", units, charge);
  }

  private static Fee fee(String code, String modifier, String place, long cents) {
    return new Fee(SCHEDULE, code, modifier, place, cents);
  }

  private static BigDecimal percent(String percent) {
    return new BigDecimal(percent);
  }
}
