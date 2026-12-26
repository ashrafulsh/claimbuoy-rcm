package io.claimbuoy.billing.application;

import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.transaction.annotation.Transactional;

public class SilenceWatch {

  private static final int AT_ONCE = 500;

  private final SilenceStore store;
  private final StatusDesk desk;
  private final Clock clock;
  private final Map<UUID, Integer> silent = new ConcurrentHashMap<>();

  public SilenceWatch(SilenceStore store, StatusDesk desk, MeterRegistry metrics, Clock clock) {
    this.store = store;
    this.desk = desk;
    this.clock = clock;
    Gauge.builder(
            "cb.claims.silent", () -> silent.values().stream().mapToInt(Integer::intValue).sum())
        .register(metrics);
  }

  @NotAudited(because = "the clock did it, nobody asked")
  @Transactional
  public void look() {
    Instant now = clock.instant();
    store.raise(now);
    desk.askLater(store.askAboutUndecided(now, AT_ONCE));
    silent.put(TenantContext.require().tenant(), store.silent());
  }
}
