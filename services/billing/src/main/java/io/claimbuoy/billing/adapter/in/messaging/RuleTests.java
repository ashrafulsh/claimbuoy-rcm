package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class RuleTests implements JobWorker {

  private record Job(UUID testRunId) {}

  private final RuleSets rules;

  RuleTests(RuleSets rules) {
    this.rules = rules;
  }

  @Override
  public String queue() {
    return "cb.billing.test-rules";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public void handle(Event job) {
    rules.test(job.payload(Job.class).testRunId());
  }
}
