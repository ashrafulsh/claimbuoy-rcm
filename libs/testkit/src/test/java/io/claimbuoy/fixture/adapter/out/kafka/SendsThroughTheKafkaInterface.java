package io.claimbuoy.fixture.adapter.out.kafka;

import org.springframework.kafka.core.KafkaOperations;

public class SendsThroughTheKafkaInterface {

  public void send(KafkaOperations<String, String> kafka) {
    kafka.send("topic", "text");
  }
}
