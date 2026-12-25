package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.application.ReasonRole;
import io.claimbuoy.ledger.application.ReasonRoleStore;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class ReasonRoles implements EventReader {

  private final ReasonRoleStore roles;

  ReasonRoles(ReasonRoleStore roles) {
    this.roles = roles;
  }

  @Override
  public String name() {
    return "reason-roles";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.reference.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<ReasonRole> changed =
        EventReader.newest(
            events,
            "RoleMapChanged",
            event -> event.payload(ReasonRole.class),
            ReasonRole::mappingId,
            ReasonRole::version);
    if (!changed.isEmpty()) {
      roles.keepNewest(changed);
    }
  }
}
