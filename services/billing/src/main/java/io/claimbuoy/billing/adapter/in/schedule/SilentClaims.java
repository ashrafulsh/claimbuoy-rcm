package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.SilenceWatch;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class SilentClaims {

  private final TenantWalk tenants;
  private final Runnable round;

  SilentClaims(TenantWalk tenants, SilenceWatch watch) {
    this.tenants = tenants;
    this.round = tenants.each("silent-claims", watch::look);
  }

  @Scheduled(cron = "0 20 * * * *", zone = "UTC")
  void look() {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }
}
