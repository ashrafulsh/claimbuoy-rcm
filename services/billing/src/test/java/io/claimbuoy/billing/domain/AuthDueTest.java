package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.PriorAuth.Urgency;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuthDueTest {

  @ParameterizedTest
  @CsvSource({
    "URGENT,72,7,2026-12-25T15:00:00Z",
    "STANDARD,72,7,2026-12-29T15:00:00Z",
    "URGENT,,7,",
    "STANDARD,72,,"
  })
  void theAnswerIsExpectedInTheTimeOfThePayer(
      Urgency urgency, Integer hours, Integer days, Instant due) {
    assertThat(urgency.due(Instant.parse("2026-12-22T15:00:00Z"), hours, days)).isEqualTo(due);
  }
}
