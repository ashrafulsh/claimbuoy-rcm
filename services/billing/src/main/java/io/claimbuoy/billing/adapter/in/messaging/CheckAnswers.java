package io.claimbuoy.billing.adapter.in.messaging;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;

import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class CheckAnswers implements EventReader {

  private enum Part {
    PARTNER,
    SEARCH
  }

  private record Answer(UUID checkId, Part part) {}

  private final SystemChecks checks;

  CheckAnswers(SystemChecks checks) {
    this.checks = checks;
  }

  @Override
  public String name() {
    return "check";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.platform.check.v1");
  }

  @Override
  public void apply(List<Event> events) {
    checks.answered(
        events.stream()
            .map(event -> event.payload(Answer.class))
            .collect(
                groupingBy(Answer::checkId, mapping(answer -> tierOf(answer.part()), toSet()))));
  }

  private static Tier tierOf(Part part) {
    return switch (part) {
      case null -> Tier.KAFKA;
      case PARTNER -> Tier.RABBIT;
      case SEARCH -> Tier.SEARCH;
    };
  }
}
