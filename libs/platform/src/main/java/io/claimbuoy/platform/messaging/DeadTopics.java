package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.messaging.Inbox.Parked;
import io.claimbuoy.platform.messaging.Inbox.Place;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

final class DeadTopics {

  private static final Duration PATIENCE = Duration.ofSeconds(8);

  private final KafkaTemplate<String, String> kafka;
  private final ConsumerFactory<String, String> consumers;

  DeadTopics(KafkaTemplate<String, String> kafka, ConsumerFactory<String, String> consumers) {
    this.kafka = kafka;
    this.consumers = consumers;
  }

  static String name(String topic) {
    return topic + Catalogue.Topic.DEAD;
  }

  Map<UUID, Place> keep(List<Received> letters) {
    Map<UUID, CompletableFuture<RecordMetadata>> sent = new HashMap<>();
    for (Received letter : letters) {
      ConsumerRecord<String, String> record = letter.record();
      sent.put(
          letter.id(),
          kafka
              .send(
                  new ProducerRecord<>(
                      name(record.topic()), null, record.key(), record.value(), record.headers()))
              .thenApply(stored -> stored.getRecordMetadata()));
    }
    Map<UUID, Place> places = new HashMap<>();
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    sent.forEach(
        (id, answer) -> {
          RecordMetadata place = answer(answer, deadline);
          places.put(id, new Place(place.partition(), place.offset()));
        });
    return places;
  }

  private static RecordMetadata answer(CompletableFuture<RecordMetadata> answer, long deadline) {
    try {
      return answer.get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS);
    } catch (ExecutionException | TimeoutException away) {
      throw new KafkaException("the dead letter topic did not take the event", away);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new KafkaException("stopped while keeping an event", stopped);
    }
  }

  Map<UUID, ConsumerRecord<String, String>> read(Collection<Parked> wanted) {
    Map<TopicPartition, LongSummaryStatistics> places =
        wanted.stream()
            .collect(
                Collectors.groupingBy(
                    parked -> new TopicPartition(name(parked.source()), parked.partition()),
                    Collectors.summarizingLong(Parked::offset)));
    Map<String, UUID> missing =
        wanted.stream()
            .collect(
                Collectors.toMap(
                    parked ->
                        name(parked.source()) + "-" + parked.partition() + "@" + parked.offset(),
                    Parked::eventId));
    Map<UUID, ConsumerRecord<String, String>> found = new HashMap<>();
    Consumer<String, String> reader = consumers.createConsumer();
    try {
      reader.assign(places.keySet());
      places.forEach((partition, offsets) -> reader.seek(partition, offsets.getMin()));
      Set<TopicPartition> unfinished = new HashSet<>(places.keySet());
      long deadline = System.nanoTime() + PATIENCE.toNanos();
      while (!unfinished.isEmpty() && deadline - System.nanoTime() > 0) {
        for (ConsumerRecord<String, String> letter : reader.poll(Duration.ofMillis(200))) {
          UUID event =
              missing.get(letter.topic() + "-" + letter.partition() + "@" + letter.offset());
          if (event != null) {
            found.put(event, letter);
          }
        }
        unfinished.removeIf(
            partition -> reader.position(partition, PATIENCE) > places.get(partition).getMax());
      }
      if (!unfinished.isEmpty()) {
        throw new KafkaException("the dead letters could not be read in time");
      }
      return found;
    } finally {
      reader.close(CloseOptions.timeout(Duration.ZERO));
    }
  }
}
