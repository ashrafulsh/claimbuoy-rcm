package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.application.PlannedVisits;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OpenQuestions {

  private final TenantWalk tenants;
  private final Runnable followUp;
  private final Runnable night;

  OpenQuestions(TenantWalk tenants, EligibilityChecks checks, PlannedVisits visits) {
    this.tenants = tenants;
    this.followUp = tenants.each("eligibility-follow-up", checks::followUp);
    this.night = tenants.each("eligibility-night", visits::beginNight);
  }

  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
  void followUp() {
    walk(followUp);
  }

  @Scheduled(cron = "0 0 * * * *", zone = "UTC")
  void night() {
    walk(night);
  }

  private void walk(Runnable round) {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }
}
