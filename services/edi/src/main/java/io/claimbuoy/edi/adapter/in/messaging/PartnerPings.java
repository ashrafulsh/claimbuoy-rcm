package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.PartnerCheck;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PartnerPings implements JobWorker {

  private record Ping(UUID checkId) {}

  private final PartnerCheck check;

  PartnerPings(PartnerCheck check) {
    this.check = check;
  }

  @Override
  public String queue() {
    return "cb.platform.ping";
  }

  @Override
  public void handle(Event job) {
    check.run(job.payload(Ping.class).checkId());
  }
}
