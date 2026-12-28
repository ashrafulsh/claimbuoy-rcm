package io.claimbuoy.ledger.adapter.in.schedule;

import io.claimbuoy.ledger.application.PostingStore.Backlog;
import io.claimbuoy.ledger.application.PostingStore.Share;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.application.ProviderLevels;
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
  private final Map<UUID, Share> shares = new ConcurrentHashMap<>();
  private final Map<UUID, Long> reviews = new ConcurrentHashMap<>();
  private final Postings postings;
  private final ProviderLevels providerLevels;
  private final Runnable round;

  public PostingWatch(
      TenantWalk tenants, Postings postings, ProviderLevels providerLevels, MeterRegistry metrics) {
    this.postings = postings;
    this.providerLevels = providerLevels;
    this.round = tenants.each("posting-watch", this::count);
    metrics.gauge("cb.posting.exceptions.open", backlogs, all -> sum(all, Backlog::exceptions));
    metrics.gauge("cb.posting.stuck", backlogs, all -> sum(all, Backlog::stuck));
    metrics.gauge("cb.posting.claims", shares, all -> sum(all, Share::claims));
    metrics.gauge("cb.posting.claims.alone", shares, all -> sum(all, Share::alone));
    metrics.gauge("cb.provider.adjustment.review.open", reviews, all -> sum(all, Long::longValue));
  }

  @Scheduled(cron = "${claimbuoy.posting-watch:30 * * * * *}", zone = "UTC")
  public void look() {
    round.run();
  }

  private void count() {
    UUID tenant = TenantContext.require().tenant();
    backlogs.put(tenant, postings.backlog());
    shares.put(tenant, postings.share());
    reviews.put(tenant, providerLevels.inReview());
  }

  private static <T> double sum(Map<UUID, T> all, ToLongFunction<T> part) {
    return all.values().stream().mapToLong(part).sum();
  }
}
