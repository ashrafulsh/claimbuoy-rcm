package io.claimbuoy.ledger.adapter.in.schedule;

import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.ProviderLevels;
import io.claimbuoy.platform.tenancy.TenantWalk;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class PostingRetries {

  private static final Logger LOG = LoggerFactory.getLogger(PostingRetries.class);

  private final PostingExceptions exceptions;
  private final ProviderLevels providerLevels;
  private final Runnable round;

  public PostingRetries(
      TenantWalk tenants, PostingExceptions exceptions, ProviderLevels providerLevels) {
    this.exceptions = exceptions;
    this.providerLevels = providerLevels;
    this.round = tenants.each("posting-retry", this::retry);
  }

  @Scheduled(cron = "${claimbuoy.posting-retry:15 * * * * *}", zone = "UTC")
  public void look() {
    round.run();
  }

  public void retry() {
    exceptions.foundLater().forEach(remittance -> alone(remittance, exceptions::retry));
    providerLevels.parked().forEach(remittance -> alone(remittance, providerLevels::move));
    providerLevels.lookAtCarried();
  }

  private static void alone(UUID remittance, Consumer<UUID> work) {
    try {
      work.accept(remittance);
    } catch (RuntimeException failure) {
      LOG.atError().setCause(failure).log("claims of {} could not be tried again", remittance);
    }
  }
}
