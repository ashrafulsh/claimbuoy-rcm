package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class BatchJobs implements JobWorker {

  private record Batch(UUID batchId, UUID practiceId, UUID payerId) {}

  private static final int AT_ONCE = 2;

  private final Outbound outbound;

  BatchJobs(Outbound outbound) {
    this.outbound = outbound;
  }

  @Override
  public String queue() {
    return "cb.edi.send-batch";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public int atOnce() {
    return AT_ONCE;
  }

  @Override
  public void handle(Event job) {
    Batch wanted = job.payload(Batch.class);
    outbound.send(wanted.batchId(), wanted.practiceId(), wanted.payerId());
  }
}
