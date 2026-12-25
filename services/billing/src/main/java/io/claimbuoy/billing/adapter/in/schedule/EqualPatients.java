package io.claimbuoy.billing.adapter.in.schedule;

import io.claimbuoy.billing.application.Patients;
import io.claimbuoy.platform.tenancy.TenantWalk;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class EqualPatients {

  private static final Logger LOG = LoggerFactory.getLogger(EqualPatients.class);

  private final TenantWalk tenants;
  private final Runnable round;

  EqualPatients(TenantWalk tenants, Patients patients) {
    this.tenants = tenants;
    this.round = tenants.each("equal-patients", () -> name(patients.equal()));
  }

  @Scheduled(cron = "0 20 2 * * *", zone = "UTC")
  void look() {
    if (!tenants.active().isEmpty()) {
      round.run();
    }
  }

  private static void name(List<List<UUID>> equal) {
    if (!equal.isEmpty()) {
      LOG.atWarn()
          .addKeyValue("patients", equal)
          .log("active patients have the same last name and birth date");
    }
  }
}
