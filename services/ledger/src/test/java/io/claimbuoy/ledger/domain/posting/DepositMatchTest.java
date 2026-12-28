package io.claimbuoy.ledger.domain.posting;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DepositMatchTest {

  @ParameterizedTest
  @CsvSource({
    "2026-12-18, 2026-12-18, 0, true",
    "2026-12-18, 2026-12-20, 0, true",
    "2026-12-18, 2026-12-23, 3, true",
    "2026-12-18, 2026-12-24, 4, false",
    "2026-12-23, 2026-12-18, 3, true",
    "2026-12-19, 2026-12-23, 3, true",
    "2026-12-18, 2027-01-08, 15, false"
  })
  void weekendsDoNotCount(LocalDate paid, LocalDate arrived, long days, boolean isMatch) {
    assertThat(BusinessDays.between(paid, arrived)).isEqualTo(days);
    assertThat(BusinessDays.match(paid, arrived)).isEqualTo(isMatch);
  }

  @ParameterizedTest
  @CsvSource({"2026-12-24, false", "2026-12-25, true", "2026-12-01, false"})
  void aDepositIsLateAfterFourDays(LocalDate today, boolean isLate) {
    assertThat(BusinessDays.isLate(LocalDate.of(2026, 12, 18), today)).isEqualTo(isLate);
  }
}
