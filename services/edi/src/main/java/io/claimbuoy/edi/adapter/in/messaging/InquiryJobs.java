package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.Inquiries;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class InquiryJobs implements JobWorker {

  private record Job(UUID checkId, String trace) {}

  private static final int AT_ONCE = 4;

  private final Inquiries work;

  InquiryJobs(Inquiries work) {
    this.work = work;
  }

  @Override
  public String queue() {
    return "cb.edi.inquiry";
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
    Job wanted = job.payload(Job.class);
    work.askAgain(wanted.checkId(), wanted.trace());
  }
}
