package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.ReferenceEvents;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.billing.domain.Tenant;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class ReferenceMessages implements ReferenceEvents {

  private static final String TOPIC = "cb.billing.reference.v1";
  private static final int NEW = 0;

  private record TenantChanged(Tenant.Status status, int version) {}

  private record PracticeChanged(
      UUID practiceId, String code, String name, String npi, String timeZone, int version) {}

  private final Outbox outbox;

  ReferenceMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void changed(Tenant tenant) {
    publish("TenantChanged", tenant.id(), null, new TenantChanged(tenant.status(), NEW));
  }

  @Override
  public void changed(Practice practice) {
    publish(
        "PracticeChanged",
        practice.id(),
        practice.id(),
        new PracticeChanged(
            practice.id(),
            practice.code(),
            practice.name(),
            practice.npi(),
            practice.timeZone(),
            practice.version()));
  }

  private void publish(String type, UUID entity, UUID practice, Object payload) {
    outbox.publish(List.of(new Message(TOPIC, type, entity, practice, payload)));
  }
}
