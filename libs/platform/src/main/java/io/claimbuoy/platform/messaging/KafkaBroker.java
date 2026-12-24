package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;

final class KafkaBroker implements Broker {

  static final String CHANNEL = "KAFKA";
  static final String TENANT = "x-cb-tenant";
  static final int HEAD_BYTES = 1024;

  private static final Logger LOG = LoggerFactory.getLogger(KafkaBroker.class);

  private final KafkaTemplate<String, String> kafka;
  private final KafkaAdmin admin;
  private final Catalogue catalogue;

  KafkaBroker(KafkaTemplate<String, String> kafka, KafkaAdmin admin, Catalogue catalogue) {
    this.kafka = kafka;
    this.admin = admin;
    this.catalogue = catalogue;
  }

  @Override
  public String channel() {
    return CHANNEL;
  }

  @Override
  public Answers send(List<Row> rows) {
    Answers answers = new Answers();
    Sends sends = new Sends(answers, KafkaBroker::refusal);
    Set<String> stopped = new HashSet<>();
    for (Row row : rows) {
      String place = row.destination() + " " + row.key();
      if (stopped.contains(row.destination()) || stopped.contains(place)) {
        continue;
      }
      if (row.body().getBytes(UTF_8).length
          > catalogue.topic(row.destination()).largestBytes() - HEAD_BYTES) {
        answers.refused().put(row.seq(), "too large");
        stopped.add(place);
        continue;
      }
      try {
        sends.add(row, kafka.send(record(row)).thenApply(stored -> null));
      } catch (KafkaException notTaken) {
        LOG.atWarn()
            .setCause(notTaken)
            .addKeyValue("topic", row.destination())
            .log("a topic takes no events");
        stopped.add(row.destination());
        answers.stopped().add(row.destination());
      }
    }
    sends.await();
    return answers;
  }

  private static ProducerRecord<String, String> record(Row row) {
    ProducerRecord<String, String> record =
        new ProducerRecord<>(row.destination(), row.key(), row.body());
    record.headers().add(TENANT, row.tenant().toString().getBytes(UTF_8));
    if (row.traceparent() != null) {
      record.headers().add(Traces.HEADER, row.traceparent().getBytes(UTF_8));
    }
    return record;
  }

  private static String refusal(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof RecordTooLargeException
          || cause instanceof SerializationException
          || cause instanceof InvalidTopicException) {
        return cause.getClass().getSimpleName();
      }
    }
    return null;
  }

  @Override
  public void repair() {
    try {
      admin.initialize();
    } catch (IllegalStateException away) {
      LOG.atWarn()
          .addKeyValue("failure", away.getClass().getSimpleName())
          .log("the topics cannot be checked");
    }
  }
}
