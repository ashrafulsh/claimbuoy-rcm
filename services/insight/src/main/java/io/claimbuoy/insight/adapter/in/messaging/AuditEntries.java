package io.claimbuoy.insight.adapter.in.messaging;

import io.claimbuoy.insight.application.AuditCopy;
import io.claimbuoy.insight.application.AuditCopyStore;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class AuditEntries implements EventReader {

  private final AuditCopyStore copies;

  AuditEntries(AuditCopyStore copies) {
    this.copies = copies;
  }

  @Override
  public String name() {
    return "audit";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.audit.entry.v1");
  }

  @Override
  public void apply(List<Event> events) {
    copies.add(events.stream().map(event -> event.payload(AuditCopy.class)).toList());
  }
}
