package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.PayerRule.FilingUnit;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DeadlineTest {

  @ParameterizedTest
  @CsvSource({
    "2026-01-15, 1,  YEAR, 2027-01-15",
    "2028-02-29, 1,  YEAR, 2029-02-28",
    "2026-09-01, 90, DAY,  2026-11-30",
    "2026-12-22, 90, DAY,  2027-03-22",
  })
  void goldenDates(LocalDate service, int value, FilingUnit unit, LocalDate last) {
    Deadline deadline = Deadline.filing(service, unit, value);

    assertThat(deadline.kind()).isEqualTo(Deadline.Kind.FILING_ORIGINAL);
    assertThat(deadline.due()).isEqualTo(last);
    assertThat(deadline.basis()).isEqualTo(new Deadline.Basis(service, unit, value));
  }

  @Test
  void aCorrectionCountsFromTheFirstAnswer() {
    Deadline deadline = Deadline.correction(LocalDate.of(2026, 12, 22), 90);

    assertThat(deadline.kind()).isEqualTo(Deadline.Kind.FILING_CORRECTED);
    assertThat(deadline.due()).isEqualTo(LocalDate.of(2027, 3, 22));
    assertThat(deadline.basis())
        .isEqualTo(new Deadline.Basis(LocalDate.of(2026, 12, 22), FilingUnit.DAY, 90));
  }
}
