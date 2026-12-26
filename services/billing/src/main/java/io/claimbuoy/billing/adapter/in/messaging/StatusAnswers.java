package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.ClaimStatuses;
import io.claimbuoy.billing.application.StatusDesk.Findings;
import io.claimbuoy.billing.application.StatusDesk.Heard;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.messaging.MessageRefused;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class StatusAnswers implements EventReader {

  private record Named(UUID inquiryId) {}

  private final ClaimStatuses statuses;

  StatusAnswers(ClaimStatuses statuses) {
    this.statuses = statuses;
  }

  @Override
  public String name() {
    return "claim-status";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.edi.answer.v1");
  }

  @Override
  public void apply(List<Event> events) {
    Map<UUID, Findings> answers = new LinkedHashMap<>();
    events.stream()
        .filter(event -> event.eventType().equals("ClaimStatusReported"))
        .forEach(
            event ->
                answers.merge(
                    inquiry(event),
                    findings(event),
                    (first, later) -> first.state() == Heard.FAILED ? later : first));
    if (!answers.isEmpty()) {
      statuses.answered(answers);
    }
  }

  private static UUID inquiry(Event event) {
    UUID inquiry = event.payload(Named.class).inquiryId();
    if (inquiry == null) {
      throw new MessageRefused("The event names no inquiry.");
    }
    return inquiry;
  }

  private static Findings findings(Event event) {
    Findings found = event.payload(Findings.class);
    if (found.state() == null
        || (found.state() == Heard.FAILED) != (found.trouble() != null)
        || found.statuses().stream().anyMatch(BatchAnswers::isIncomplete)) {
      throw new MessageRefused("The event names no state or no status.");
    }
    return found;
  }
}
