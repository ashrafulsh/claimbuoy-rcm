package io.claimbuoy.billing.domain;

import static io.claimbuoy.billing.domain.CheckStatus.FAILED;
import static io.claimbuoy.billing.domain.CheckStatus.PASSED;
import static io.claimbuoy.billing.domain.CheckStatus.RUNNING;
import static io.claimbuoy.billing.domain.Tier.KAFKA;
import static io.claimbuoy.billing.domain.Tier.POSTGRES;
import static io.claimbuoy.billing.domain.Tier.RABBIT;
import static io.claimbuoy.billing.domain.Tier.REDIS;
import static io.claimbuoy.billing.domain.Tier.SEARCH;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SystemCheckTest {

  private static final Instant START = Instant.parse("2026-12-24T08:00:00Z");
  private static final Set<Tier> ALL = EnumSet.allOf(Tier.class);

  @ParameterizedTest
  @EnumSource(Tier.class)
  void passesOnlyWhenAllFiveAnswered(Tier last) {
    SystemCheck check = SystemCheck.startedAt(START, ALL);
    for (Tier tier : EnumSet.complementOf(EnumSet.of(last))) {
      check = check.answered(tier, START.plusMillis(40));
    }
    assertThat(check.statusAt(START.plusSeconds(1))).isEqualTo(RUNNING);

    check = check.answered(last, START.plusMillis(90));

    assertThat(check.statusAt(START.plusSeconds(1))).isEqualTo(PASSED);
    assertThat(check.millisecondsOf(last)).hasValue(90);
  }

  @Test
  void failsAfterFifteenSeconds() {
    SystemCheck check =
        SystemCheck.startedAt(START, ALL)
            .answered(POSTGRES, START.plusMillis(3))
            .answered(KAFKA, START.plusMillis(30))
            .answered(REDIS, START.plusMillis(5))
            .answered(SEARCH, START.plusMillis(60));

    assertThat(check.statusAt(START.plusMillis(14_999))).isEqualTo(RUNNING);
    assertThat(check.statusAt(START.plusSeconds(15))).isEqualTo(FAILED);
    assertThat(check.missing()).containsExactly(RABBIT);
  }

  @Test
  void answerAfterTheLimitChangesNothing() {
    SystemCheck check = SystemCheck.startedAt(START, Set.of(KAFKA));

    SystemCheck late = check.answered(KAFKA, START.plusSeconds(16));

    assertThat(late).isEqualTo(check);
    assertThat(late.statusAt(START.plusSeconds(16))).isEqualTo(FAILED);
  }

  @Test
  void firstAnswerCounts() {
    SystemCheck check =
        SystemCheck.startedAt(START, Set.of(KAFKA, REDIS))
            .answered(KAFKA, START.plusMillis(10))
            .answered(KAFKA, START.plusMillis(500));

    assertThat(check.millisecondsOf(KAFKA)).hasValue(10);
  }

  @Test
  void tierThatIsOffIsNotWaitedFor() {
    SystemCheck check =
        SystemCheck.startedAt(START, Set.of(POSTGRES)).answered(POSTGRES, START.plusMillis(2));

    assertThat(check.statusAt(START.plus(Duration.ofMillis(3)))).isEqualTo(PASSED);
    assertThat(check.expects(SEARCH)).isFalse();
    assertThat(check.answered(SEARCH, START.plusMillis(4))).isEqualTo(check);
  }

  @Test
  void clockThatWentBackGivesNoNegativeTime() {
    SystemCheck check = SystemCheck.startedAt(START, Set.of(KAFKA));

    assertThat(check.answered(KAFKA, START.minusMillis(5)).millisecondsOf(KAFKA)).hasValue(0);
  }
}
