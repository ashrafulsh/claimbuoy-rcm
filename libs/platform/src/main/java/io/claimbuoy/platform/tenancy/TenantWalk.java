package io.claimbuoy.platform.tenancy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TenantWalk {

  public interface ActiveTenants {
    List<UUID> ids();
  }

  private static final Logger LOG = LoggerFactory.getLogger(TenantWalk.class);

  private final ActiveTenants tenants;
  private final MeterRegistry metrics;

  public TenantWalk(ActiveTenants tenants, MeterRegistry metrics) {
    this.tenants = tenants;
    this.metrics = metrics;
  }

  public List<UUID> active() {
    return tenants.ids();
  }

  public Runnable each(String schedule, Runnable work) {
    Counter failures = metrics.counter("cb.schedule.failed", "schedule", schedule);
    return () -> walk(schedule, work, failures);
  }

  private void walk(String schedule, Runnable work, Counter failures) {
    List<UUID> active =
        tenants.ids().stream().filter(tenant -> !tenant.equals(TenantScope.SYSTEM)).toList();
    if (active.isEmpty()) {
      failures.increment();
      throw new IllegalStateException(schedule + " found no tenant");
    }
    for (UUID tenant : active) {
      try {
        TenantContext.run(TenantScope.wholeTenant(tenant), work);
      } catch (RuntimeException failure) {
        LOG.atError()
            .setCause(failure)
            .addKeyValue("schedule", schedule)
            .log("a schedule failed for the tenant {}", tenant);
        failures.increment();
      }
    }
  }
}
