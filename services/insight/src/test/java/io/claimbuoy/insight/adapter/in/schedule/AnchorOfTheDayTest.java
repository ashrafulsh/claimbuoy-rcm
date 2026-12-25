package io.claimbuoy.insight.adapter.in.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class AnchorOfTheDayTest {

  @Test
  void aDayWithoutItsAnchorIsCounted() {
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    AnchorOfTheDay withoutItsWork = new AnchorOfTheDay(null, metrics);

    assertThatThrownBy(withoutItsWork::write).isInstanceOf(NullPointerException.class);

    assertThat(metrics.get("cb.schedule.failed").tag("schedule", "audit-anchor").counter().count())
        .isEqualTo(1);
  }
}
