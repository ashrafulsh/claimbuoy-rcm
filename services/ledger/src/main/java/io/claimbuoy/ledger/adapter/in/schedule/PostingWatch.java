package io.claimbuoy.ledger.adapter.in.schedule;

import io.claimbuoy.ledger.application.PostingStore.Backlog;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToLongFunction;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PostingWatch {

  private final Map<UUID, Backlog> backlogs = new ConcurrentHashMap<>();
  private final Postings postings;
  private final Runnable round;

  public PostingWatch(TenantWalk tenants, Postings postings, MeterRegistry metrics) {
    this.postings = postings;
    this.round = tenants.each("posting-watch", this::count);
    metrics.gauge("cb.posting.exceptions.open", backlogs, all -> sum(all, Backlog::exceptions));
    metrics.gauge("cb.posting.stuck", backlogs, all -> sum(all, Backlog::stuck));
  }

  @Scheduled(cron = "${claimbuoy.posting-watch:30 * * * * *}", zone = "UTC")
  public void look() {
    round.run();
  }

  private void count() {
    backlogs.put(TenantContext.require().tenant(), postings.backlog());
  }

  private static double sum(Map<UUID, Backlog> all, ToLongFunction<Backlog> part) {
    return all.values().stream().mapToLong(part).sum();
  }
}
