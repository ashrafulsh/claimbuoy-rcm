package io.claimbuoy.platform.audit;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

final class AuditWatch {

  private static final Logger LOG = LoggerFactory.getLogger(AuditWatch.class);
  private static final double WHOLE = 1;
  private static final double BROKEN = 0;

  private final String service;
  private final AuditVerifier verifier;
  private final Anchors anchors;
  private final Supplier<List<UUID>> tenants;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Counter failures;
  private volatile double state = Double.NaN;
  private LocalDate done;

  AuditWatch(
      String service,
      AuditVerifier verifier,
      Anchors anchors,
      Supplier<List<UUID>> tenants,
      PlatformTransactionManager transactions,
      Clock clock,
      MeterRegistry metrics) {
    this.service = service;
    this.verifier = verifier;
    this.anchors = anchors;
    this.tenants = tenants;
    this.transaction = new TransactionTemplate(transactions);
    this.transaction.setReadOnly(true);
    this.clock = clock;
    this.failures = metrics.counter("cb.schedule.failed", "schedule", "audit-watch");
    Gauge.builder("cb.audit.chain.ok", () -> state).tag("service", service).register(metrics);
  }

  void look() {
    LocalDate today = LocalDate.now(clock);
    if (today.equals(done)) {
      return;
    }
    try {
      look(today);
    } catch (RuntimeException failure) {
      failed(failure);
    }
  }

  private void look(LocalDate today) {
    Map<UUID, List<AuditVerifier.Anchor>> written =
        anchors.all().stream()
            .filter(anchor -> anchor.service().equals(service))
            .collect(Collectors.groupingBy(AuditVerifier.Anchor::tenant));
    Set<UUID> everybody = new TreeSet<>(tenants.get());
    everybody.add(TenantScope.SYSTEM);
    everybody.addAll(written.keySet());
    int broken = 0;
    int unchecked = 0;
    for (UUID tenant : everybody) {
      try {
        Long at = check(tenant, written.getOrDefault(tenant, List.of())).broken();
        if (at != null) {
          LOG.error("the audit chain of the tenant {} is broken at {}", tenant, at);
          broken++;
        }
      } catch (RuntimeException failure) {
        failed(failure);
        unchecked++;
      }
    }
    if (broken > 0) {
      state = BROKEN;
    } else if (unchecked == 0) {
      state = WHOLE;
      done = today;
    }
  }

  private void failed(RuntimeException failure) {
    LOG.error("an audit chain could not be checked", failure);
    failures.increment();
  }

  private AuditVerifier.Chain check(UUID tenant, List<AuditVerifier.Anchor> written) {
    return TenantContext.<AuditVerifier.Chain, RuntimeException>call(
        TenantScope.wholeTenant(tenant),
        () -> transaction.execute(status -> verifier.check(written)));
  }
}
