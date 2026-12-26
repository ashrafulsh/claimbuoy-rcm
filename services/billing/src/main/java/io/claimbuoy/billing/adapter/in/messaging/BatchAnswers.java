package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.ClaimStore.BatchState;
import io.claimbuoy.billing.application.Submissions;
import io.claimbuoy.billing.application.Submissions.Left;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.messaging.MessageRefused;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class BatchAnswers implements EventReader {

  private enum Held {
    UNKNOWN,
    HELD,
    REFUSED
  }

  private record Answer(UUID batchId, Held state, String code, List<Omitted> claims) {}

  private record Omitted(UUID submissionId, String field, String code) {}

  private final Submissions submissions;

  BatchAnswers(Submissions submissions) {
    this.submissions = submissions;
  }

  @Override
  public String name() {
    return "batch";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.edi.answer.v1");
  }

  @Override
  public void apply(List<Event> events) {
    events.stream().filter(event -> event.eventType().startsWith("Batch")).forEach(this::apply);
  }

  private void apply(Event event) {
    Answer answer = event.payload(Answer.class);
    if (answer.batchId() == null) {
      throw new MessageRefused("The event names no batch.");
    }
    switch (event.eventType()) {
      case "BatchSent" -> submissions.sent(answer.batchId(), event.occurredAt());
      case "BatchAbandoned" -> submissions.abandoned(answer.batchId(), event.occurredAt());
      case "BatchArrivedLate" -> submissions.arrivedLate(answer.batchId());
      case "BatchHeld" -> {
        if (answer.state() == null) {
          throw new MessageRefused("The event names no state.");
        }
        submissions.held(
            answer.batchId(),
            BatchState.valueOf(answer.state().name()),
            answer.code(),
            event.occurredAt());
      }
      case "BatchClaimsOmitted" -> {
        if (answer.claims() == null
            || answer.claims().stream()
                .anyMatch(one -> one == null || one.submissionId() == null || one.code() == null)) {
          throw new MessageRefused("The event names no claims.");
        }
        submissions.omitted(
            answer.batchId(),
            answer.claims().stream()
                .map(one -> new Left(one.submissionId(), one.field(), one.code()))
                .toList(),
            event.occurredAt());
      }
      default -> {}
    }
  }
}
