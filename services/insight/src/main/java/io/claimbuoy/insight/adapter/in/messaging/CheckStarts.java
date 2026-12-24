package io.claimbuoy.insight.adapter.in.messaging;

import io.claimbuoy.insight.application.SearchCheck;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class CheckStarts implements EventReader {

  private record Started(UUID checkId) {}

  private final SearchCheck check;

  CheckStarts(SearchCheck check) {
    this.check = check;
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
    List<UUID> started =
        events.stream()
            .filter(event -> event.eventType().equals("SystemCheckStarted"))
            .map(event -> event.payload(Started.class).checkId())
            .toList();
    if (!started.isEmpty()) {
      check.run(started);
    }
  }
}
