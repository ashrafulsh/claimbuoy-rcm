package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.Claims;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class MissedDeadlines {

  private final TenantWalk tenants;
  private final Runnable round;

  MissedDeadlines(TenantWalk tenants, Claims claims) {
    this.tenants = tenants;
    this.round = tenants.each("missed-deadlines", claims::missDeadlines);
  }

  @Scheduled(cron = "0 5 * * * *", zone = "UTC")
  void look() {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }
}
