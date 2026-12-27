package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.adapter.in.batch.RemitReading;
import io.claimbuoy.edi.application.FileMetrics;
import io.claimbuoy.edi.application.RemitIntake;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class RemitJobs implements JobWorker {

  private record Read(UUID rawFileId) {}

  private record Release(UUID remittanceId) {}

  private final RemitReading reading;
  private final RemitIntake intake;
  private final FileMetrics metrics;

  RemitJobs(RemitReading reading, RemitIntake intake, FileMetrics metrics) {
    this.reading = reading;
    this.intake = intake;
    this.metrics = metrics;
  }

  @Override
  public String queue() {
    return "cb.edi.read-remittance";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public void handle(Event job) {
    if (job.eventType().equals("ReleaseRemittance")) {
      intake.release(job.payload(Release.class).remittanceId());
    } else {
      metrics.readRemittance(() -> reading.read(job.payload(Read.class).rawFileId()));
    }
  }
}
