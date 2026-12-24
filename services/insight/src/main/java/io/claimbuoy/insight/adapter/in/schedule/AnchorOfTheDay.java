package io.claimbuoy.insight.adapter.in.schedule;

import io.claimbuoy.insight.application.DailyAnchor;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class AnchorOfTheDay {

  private final DailyAnchor anchor;
  private final Counter failures;

  AnchorOfTheDay(DailyAnchor anchor, MeterRegistry metrics) {
    this.anchor = anchor;
    this.failures = metrics.counter("cb.schedule.failed", "schedule", "audit-anchor");
  }

  @Scheduled(initialDelay = 5, fixedDelay = 60, timeUnit = TimeUnit.MINUTES)
  void write() {
    try {
      anchor.write();
    } catch (RuntimeException failure) {
      failures.increment();
      throw failure;
    }
  }
}
