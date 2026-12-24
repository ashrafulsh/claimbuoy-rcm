package io.claimbuoy.insight.adapter.in.kafka;

import io.claimbuoy.insight.application.SearchCheck;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
class SliceStarts {

  private final SearchCheck check;
  private final SliceMessages messages;

  SliceStarts(SearchCheck check, SliceMessages messages) {
    this.check = check;
    this.messages = messages;
  }

  @KafkaListener(topics = SliceMessages.TOPIC)
  void receive(String message) {
    SliceEvent event = messages.read(message);
    if (event.kind() == SliceEvent.Kind.STARTED) {
      check.run(event.checkId());
    }
  }
}
