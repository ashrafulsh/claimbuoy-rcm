package io.claimbuoy.billing.adapter.in.kafka;

import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
class SliceAnswers {

  private final SystemChecks checks;
  private final SliceMessages messages;

  SliceAnswers(SystemChecks checks, SliceMessages messages) {
    this.checks = checks;
    this.messages = messages;
  }

  @KafkaListener(topics = SliceMessages.TOPIC)
  void receive(String message) {
    SliceEvent event = messages.read(message);
    checks.answered(event.checkId(), tierOf(event));
  }

  private static Tier tierOf(SliceEvent event) {
    return switch (event.kind()) {
      case STARTED -> Tier.KAFKA;
      case PARTNER_ANSWERED -> Tier.RABBIT;
      case SEARCH_ANSWERED -> Tier.SEARCH;
    };
  }
}
