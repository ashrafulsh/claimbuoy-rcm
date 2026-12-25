package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.State;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class EligibilityAnswers implements EventReader {

  private record Named(UUID checkId) {}

  private final EligibilityChecks checks;

  EligibilityAnswers(EligibilityChecks checks) {
    this.checks = checks;
  }

  @Override
  public String name() {
    return "eligibility";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.edi.answer.v1");
  }

  @Override
  public void apply(List<Event> events) {
    Map<UUID, Findings> answers = new LinkedHashMap<>();
    events.stream()
        .filter(event -> event.eventType().equals("EligibilityAnswered"))
        .forEach(
            event ->
                answers.merge(
                    event.payload(Named.class).checkId(),
                    event.payload(Findings.class),
                    (first, later) -> first.state() == State.FAILED ? later : first));
    if (!answers.isEmpty()) {
      checks.answered(answers);
    }
  }
}
