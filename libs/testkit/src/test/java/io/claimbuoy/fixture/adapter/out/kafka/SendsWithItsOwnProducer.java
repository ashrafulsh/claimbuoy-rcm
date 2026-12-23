package io.claimbuoy.fixture.adapter.out.kafka;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;

public class SendsWithItsOwnProducer {

  public void send(KafkaProducer<String, String> producer) {
    producer.send(new ProducerRecord<>("topic", "text"));
  }
}
