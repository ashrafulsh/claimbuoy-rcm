package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.RuleTester;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class RuleTestJobs implements RuleTester {

  private record Job(UUID testRunId) {}

  private final Outbox outbox;

  RuleTestJobs(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void test(UUID testRun) {
    outbox.enqueue(
        List.of(
            new Message("cb.billing.test-rules", "TestRules", testRun, null, new Job(testRun))));
  }
}
