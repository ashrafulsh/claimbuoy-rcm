package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.SystemChecks;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OverdueChecks {

  private final SystemChecks checks;

  OverdueChecks(SystemChecks checks) {
    this.checks = checks;
  }

  @Scheduled(fixedDelay = 1000)
  void fail() {
    checks.failOverdue();
  }
}
