package io.claimbuoy.edi.adapter.in.rabbit;

import io.claimbuoy.edi.application.PartnerCheck;
import io.claimbuoy.platform.slice.SliceMessages;
import java.util.UUID;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
class PartnerPings {

  private final PartnerCheck check;

  PartnerPings(PartnerCheck check) {
    this.check = check;
  }

  @RabbitListener(queues = SliceMessages.QUEUE)
  void receive(String checkId) {
    check.run(UUID.fromString(checkId));
  }
}
