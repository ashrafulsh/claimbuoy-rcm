package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.CodeSets;
import io.claimbuoy.billing.application.FeeSchedules;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class AbandonedLoads {

  private final TenantWalk tenants;
  private final Runnable round;

  AbandonedLoads(TenantWalk tenants, CodeSets sets, FeeSchedules schedules) {
    this.tenants = tenants;
    this.round =
        tenants.each(
            "abandoned-loads",
            () -> {
              sets.removeAbandonedLoads();
              schedules.removeAbandonedLoads();
            });
  }

  @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT6H")
  void remove() {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }
}
