package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.PriorAuthStore.Entered;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class AuthorizationMetrics {

  private final MeterRegistry metrics;
  private final Map<UUID, Long> late = new ConcurrentHashMap<>();

  public AuthorizationMetrics(MeterRegistry metrics) {
    this.metrics = metrics;
    metrics.gauge(
        "cb.priorauth.late",
        late,
        known -> known.values().stream().mapToLong(Long::longValue).sum());
  }

  void count(List<Entered> entered) {
    entered.forEach(
        one ->
            metrics
                .counter("cb.priorauth", "route", one.route().name(), "state", one.state().name())
                .increment());
  }

  void late(long count) {
    late.put(TenantContext.require().tenant(), count);
  }
}
