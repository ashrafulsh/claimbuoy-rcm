package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PartnerPolls implements JobWorker {

  private record Job(UUID partnerId) {}

  private static final int AT_ONCE = 4;

  private final Polls work;

  PartnerPolls(Polls work) {
    this.work = work;
  }

  @Override
  public String queue() {
    return "cb.edi.poll-partner";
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
    work.poll(job.payload(Job.class).partnerId());
  }
}
