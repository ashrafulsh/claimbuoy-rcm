package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.Processing;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class FileJobs implements JobWorker {

  private record Job(UUID rawFileId) {}

  private final Processing work;

  FileJobs(Processing work) {
    this.work = work;
  }

  @Override
  public String queue() {
    return "cb.edi.process-file";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public void handle(Event job) {
    work.process(job.payload(Job.class).rawFileId());
  }
}
