package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.SystemCheck;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

public class SystemChecks {

  private static final Logger LOG = LoggerFactory.getLogger(SystemChecks.class);

  private final SystemCheckStore store;
  private final CheckAnnouncer announcer;
  private final CheckedTiers tiers;
  private final Clock clock;
  private final Executor background;
  private final Audit audit;
  private final TransactionTemplate transaction;

  public SystemChecks(
      SystemCheckStore store,
      CheckAnnouncer announcer,
      CheckedTiers tiers,
      Clock clock,
      Executor background,
      Audit audit,
      TransactionTemplate transaction) {
    this.store = store;
    this.announcer = announcer;
    this.tiers = tiers;
    this.clock = clock;
    this.background = background;
    this.audit = audit;
    this.transaction = transaction;
  }

  @Audited(AuditAction.SYSTEM_CHECK_STARTED)
  public UUID start() {
    SystemCheck check = SystemCheck.startedAt(clock.instant(), tiers.expected());
    UUID id =
        inTransaction(
            () -> {
              UUID added = store.add(check);
              announcer.announce(added);
              audit.note(AuditSubject.SYSTEM_CHECK, added, null);
              return added;
            });
    answered(Map.of(id, Set.of(Tier.POSTGRES)));
    background.execute(() -> askRedis(id));
    return id;
  }

  public Optional<SystemCheck> find(UUID id) {
    return store.find(id);
  }

  public void answered(Map<UUID, Set<Tier>> answers) {
    Instant now = clock.instant();
    inTransaction(
        () -> {
          Map<UUID, SystemCheck> checks = new HashMap<>(store.findForUpdate(answers.keySet()));
          checks.replaceAll(
              (id, check) -> {
                SystemCheck changed = check;
                for (Tier tier : answers.get(id)) {
                  changed = changed.answered(tier, now);
                }
                return changed;
              });
          store.save(checks, now);
          return checks;
        });
  }

  public int failOverdue() {
    Instant now = clock.instant();
    return store.failStartedBefore(now.minus(SystemCheck.LIMIT), now);
  }

  private <T> T inTransaction(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.system(null), () -> transaction.execute(status -> work.get()));
  }

  private void askRedis(UUID id) {
    try {
      announcer.rememberLast(id);
      answered(Map.of(id, Set.of(Tier.REDIS)));
    } catch (RuntimeException outage) {
      LOG.warn("system check {}: Redis does not work", id, outage);
    }
  }
}
