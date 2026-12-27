package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.adapter.in.batch.RemitPosting;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PostingJobs implements JobWorker {

  private record Post(UUID remittanceId) {}

  private final RemitPosting posting;
  private final MeterRegistry metrics;

  PostingJobs(RemitPosting posting, MeterRegistry metrics) {
    this.posting = posting;
    this.metrics = metrics;
  }

  @Override
  public String queue() {
    return "cb.ledger.post-remittance";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public void handle(Event job) {
    metrics.timer("cb.posting").record(() -> posting.post(job.payload(Post.class).remittanceId()));
  }
}
