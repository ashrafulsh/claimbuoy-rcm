package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.Submissions;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class QueueAge {

  private final TenantWalk tenants;
  private final Runnable round;

  QueueAge(TenantWalk tenants, Submissions submissions) {
    this.tenants = tenants;
    this.round = tenants.each("claim-queue-age", submissions::measure);
  }

  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
  void look() {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }
}
