package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.SystemChecks;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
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
