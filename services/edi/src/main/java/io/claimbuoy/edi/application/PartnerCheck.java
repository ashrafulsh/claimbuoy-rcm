package io.claimbuoy.edi.application;

import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
@NotAudited(because = "the start of the system check has the entry")
public class PartnerCheck {

  private final PingLine partner;
  private final Outbox outbox;

  PartnerCheck(PingLine partner, Outbox outbox) {
    this.partner = partner;
    this.outbox = outbox;
  }

  public void run(UUID checkId) {
    partner.ping();
    outbox.publish(
        List.of(
            new Message(
                "cb.platform.check.v1",
                "SystemCheckAnswered",
                checkId,
                null,
                Map.of("checkId", checkId, "part", "PARTNER"))));
  }
}
