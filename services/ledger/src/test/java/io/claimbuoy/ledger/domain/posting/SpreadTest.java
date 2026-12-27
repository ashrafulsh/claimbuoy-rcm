package io.claimbuoy.ledger.domain.posting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class SpreadTest {

  @Test
  void tenDollarsOverTheTwoLinesOfGv03() {
    assertThat(Spread.over(1_000, List.of(15_000L, 9_000L))).containsExactly(625L, 375L);
  }

  @Test
  void theCentThatIsLeftGoesToTheSmallerLineNumber() {
    assertThat(Spread.over(1, List.of(5_000L, 5_000L, 5_000L))).containsExactly(1L, 0L, 0L);
    assertThat(Spread.over(2, List.of(5_000L, 5_000L, 5_000L))).containsExactly(1L, 1L, 0L);
  }

  @Test
  void theCentThatIsLeftGoesToTheLargestRemainder() {
    assertThat(Spread.over(100, List.of(1L, 2L))).containsExactly(33L, 67L);
    assertThat(Spread.over(10, List.of(1L, 1L, 5L))).containsExactly(2L, 1L, 7L);
  }

  @Test
  void anAmountBelowZeroIsTheMirror() {
    assertThat(Spread.over(-1_000, List.of(15_000L, 9_000L))).containsExactly(-625L, -375L);
    assertThat(Spread.over(-1, List.of(5_000L, 5_000L, 5_000L))).containsExactly(-1L, 0L, 0L);
  }

  @Test
  void nothingIsSpreadAsNothing() {
    assertThat(Spread.over(0, List.of(15_000L, 0L))).containsExactly(0L, 0L);
    assertThat(Spread.over(0, List.of())).isEmpty();
  }

  @Test
  void linesWithoutAChargeCarryNothing() {
    assertThat(Spread.over(7, List.of(0L, 9_000L))).containsExactly(0L, 7L);
    assertThatThrownBy(() -> Spread.over(7, List.of(0L, 0L)))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void theLargestAmountsDoNotRunAround() {
    long most = 499_999_999_950L;
    assertThat(Spread.over(most, List.of(most, most))).containsExactly(most / 2, most / 2);
  }

  @Test
  void thePartsAlwaysMakeTheWhole() {
    RandomGenerator random = RandomGenerator.of("L64X128MixRandom");
    for (int turn = 0; turn < 2_000; turn++) {
      long amount = random.nextLong(-1_000_000, 1_000_000);
      List<Long> charges = random.longs(random.nextInt(1, 20), 1, 100_000).boxed().toList();
      List<Long> parts = Spread.over(amount, charges);
      assertThat(parts.stream().mapToLong(Long::longValue).sum())
          .as("%s over %s", amount, charges)
          .isEqualTo(amount);
    }
  }
}
