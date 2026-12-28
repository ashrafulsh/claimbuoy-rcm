package io.claimbuoy.ledger.adapter.in.schedule;

import io.claimbuoy.ledger.application.Deposits;
import io.claimbuoy.ledger.application.PostingViews;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class DepositMatching {

  private final Map<UUID, Long> late = new ConcurrentHashMap<>();
  private final Deposits deposits;
  private final PostingViews postings;
  private final Runnable round;

  public DepositMatching(
      TenantWalk tenants, Deposits deposits, PostingViews postings, MeterRegistry metrics) {
    this.deposits = deposits;
    this.postings = postings;
    this.round = tenants.each("deposit-matching", this::match);
    metrics.gauge(
        "cb.deposit.late.open",
        late,
        all -> all.values().stream().mapToLong(Long::longValue).sum());
  }

  @Scheduled(cron = "${claimbuoy.deposit-matching:45 * * * * *}", zone = "UTC")
  public void look() {
    round.run();
  }

  public void match() {
    deposits.match();
    late.put(TenantContext.require().tenant(), postings.late());
  }
}
