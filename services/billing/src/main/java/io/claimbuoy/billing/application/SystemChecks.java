package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.SystemCheck;
import io.claimbuoy.billing.domain.Tier;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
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
  private final TransactionTemplate transaction;

  public SystemChecks(
      SystemCheckStore store,
      CheckAnnouncer announcer,
      CheckedTiers tiers,
      Clock clock,
      Executor background,
      TransactionTemplate transaction) {
    this.store = store;
    this.announcer = announcer;
    this.tiers = tiers;
    this.clock = clock;
    this.background = background;
    this.transaction = transaction;
  }

  public UUID start() {
    SystemCheck check = SystemCheck.startedAt(clock.instant(), tiers.expected());
    UUID id = transaction.execute(status -> store.add(check));
    answered(id, Tier.POSTGRES);
    inBackground(id, Tier.KAFKA, () -> announcer.announceOnKafka(id));
    inBackground(id, Tier.RABBIT, () -> announcer.askPartner(id));
    inBackground(
        id,
        Tier.REDIS,
        () -> {
          announcer.rememberLast(id);
          answered(id, Tier.REDIS);
        });
    return id;
  }

  public Optional<SystemCheck> find(UUID id) {
    return store.find(id);
  }

  public void answered(UUID id, Tier tier) {
    Instant now = clock.instant();
    transaction.executeWithoutResult(
        status ->
            store
                .findForUpdate(id)
                .ifPresent(check -> store.save(id, check.answered(tier, now), now)));
  }

  public int failOverdue() {
    Instant now = clock.instant();
    return store.failStartedBefore(now.minus(SystemCheck.LIMIT), now);
  }

  private void inBackground(UUID id, Tier tier, Runnable step) {
    background.execute(
        () -> {
          try {
            step.run();
          } catch (RuntimeException outage) {
            LOG.warn("system check {}: {} does not work", id, tier, outage);
          }
        });
  }
}
