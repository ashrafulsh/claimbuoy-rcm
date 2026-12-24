package io.claimbuoy.edi.application;

import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("slice")
public class PartnerCheck {

  private final Partner partner;
  private final SliceMessages messages;

  PartnerCheck(Partner partner, SliceMessages messages) {
    this.partner = partner;
    this.messages = messages;
  }

  public void run(UUID checkId) {
    partner.ping();
    messages.publish(new SliceEvent(SliceEvent.Kind.PARTNER_ANSWERED, checkId));
  }
}
