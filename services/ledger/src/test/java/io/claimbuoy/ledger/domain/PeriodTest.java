package io.claimbuoy.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PeriodTest {

  private static final LocalDate OCTOBER = LocalDate.of(2026, 10, 1);
  private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);
  private static final LocalDate DECEMBER = LocalDate.of(2026, 12, 1);
  private static final LocalDate ASKED = LocalDate.of(2026, 11, 30);

  @Test
  void closedMonthMovesDate() {
    assertThat(Period.dayFor(ASKED, Set.of(NOVEMBER))).isEqualTo(DECEMBER);
  }

  @Test
  void anOpenMonthKeepsTheDate() {
    assertThat(Period.dayFor(ASKED, Set.of())).isEqualTo(ASKED);
    assertThat(Period.dayFor(ASKED, Set.of(OCTOBER, DECEMBER))).isEqualTo(ASKED);
  }

  @Test
  void theDateNeverMovesBackIntoAnOlderOpenMonth() {
    assertThat(Period.dayFor(ASKED, Set.of(NOVEMBER, DECEMBER)))
        .isEqualTo(LocalDate.of(2027, 1, 1));
  }

  @ParameterizedTest
  @CsvSource({
    "2026-11-01, false",
    "2026-11-30, false",
    "2026-12-01, true",
    "2027-05-04, true",
    "2026-10-31, false"
  })
  void aMonthIsOverOnTheFirstDayAfterIt(LocalDate today, boolean over) {
    assertThat(Period.isOver(NOVEMBER, today)).isEqualTo(over);
  }

  @Test
  void aDayKnowsItsMonth() {
    assertThat(Period.monthOf(ASKED)).isEqualTo(NOVEMBER);
    assertThat(Period.monthOf(NOVEMBER)).isEqualTo(NOVEMBER);
  }
}
