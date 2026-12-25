package io.claimbuoy.edi.adapter.in.schedule;

import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class PartnerSchedule {

  private final Runnable round;

  PartnerSchedule(TenantWalk tenants, Polls polls) {
    this.round = tenants.each("partner-poll", polls::begin);
  }

  @Scheduled(
      initialDelayString = "${claimbuoy.partner-round.first:PT1M}",
      fixedDelayString = "${claimbuoy.partner-round.every:PT10S}")
  void begin() {
    round.run();
  }
}
