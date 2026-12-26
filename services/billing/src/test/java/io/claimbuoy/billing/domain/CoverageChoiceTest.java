package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Coverage.Terms;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CoverageChoiceTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 25);

  @Test
  void selfPayWhenNoCoverage() {
    assertThat(Coverage.on(DAY, List.of())).isEmpty();
    assertThat(
            Coverage.on(
                DAY,
                List.of(
                    coverage(1, DAY.minusYears(1), DAY.minusDays(1), Patient.Status.ACTIVE),
                    coverage(1, DAY.plusDays(1), null, Patient.Status.ACTIVE),
                    coverage(2, DAY.minusYears(1), null, Patient.Status.INACTIVE))))
        .isEmpty();
  }

  @Test
  void everyCoverageOfTheDayIsThereTheFirstOneFirst() {
    Coverage second = coverage(2, DAY.minusYears(1), null, Patient.Status.ACTIVE);
    Coverage first = coverage(1, DAY, DAY, Patient.Status.ACTIVE);

    assertThat(Coverage.on(DAY, List.of(second, first))).containsExactly(first, second);
  }

  private static Coverage coverage(
      int order, LocalDate from, LocalDate until, Patient.Status status) {
    return new Coverage(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new Terms(
            UUID.randomUUID(), order, Relationship.SELF, "ZZM0000001", null, new Days(from, until)),
        status,
        1);
  }
}
