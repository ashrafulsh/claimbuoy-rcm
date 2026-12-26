package io.claimbuoy.edi.adapter.in.schedule;

import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.platform.tenancy.TenantWalk;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class BatchSchedule {

  private final Runnable round;

  BatchSchedule(TenantWalk tenants, Outbound outbound) {
    this.round = tenants.each("batch-watch", outbound::begin);
  }

  @Scheduled(
      initialDelayString = "${claimbuoy.batch-watch.first:PT1M}",
      fixedDelayString = "${claimbuoy.batch-watch.every:PT1M}")
  void begin() {
    round.run();
  }
}
