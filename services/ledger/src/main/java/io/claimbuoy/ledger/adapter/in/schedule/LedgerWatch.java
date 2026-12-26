package io.claimbuoy.ledger.adapter.in.schedule;

import io.claimbuoy.ledger.application.LedgerChecks;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class LedgerWatch {

  private static final Logger LOG = LoggerFactory.getLogger(LedgerWatch.class);

  private final Map<UUID, BigDecimal> differences = new ConcurrentHashMap<>();
  private final LedgerChecks checks;
  private final Runnable round;

  public LedgerWatch(TenantWalk tenants, LedgerChecks checks, MeterRegistry metrics) {
    this.checks = checks;
    this.round = tenants.each("ledger-check", this::check);
    metrics.gauge("cb.ledger.difference.cents", differences, LedgerWatch::sum);
  }

  @Scheduled(cron = "${claimbuoy.ledger-check:0 40 2 * * *}", zone = "UTC")
  public void look() {
    round.run();
  }

  private void check() {
    UUID tenant = TenantContext.require().tenant();
    BigDecimal difference = checks.check();
    differences.put(tenant, difference);
    if (difference.signum() != 0) {
      LOG.atError()
          .addKeyValue("difference_cents", difference)
          .log("the journal and the balances of the tenant {} differ", tenant);
    }
  }

  private static double sum(Map<UUID, BigDecimal> differences) {
    return differences.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue();
  }
}
