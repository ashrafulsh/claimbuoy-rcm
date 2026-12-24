package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.platform.messaging.Inbox.Place;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class PollListener {

  interface Pauses {
    void pause(TopicPartition partition, Duration delay);
  }

  private record Stop(long offset, int tries, Duration delay) {}

  private static final Logger LOG = LoggerFactory.getLogger(PollListener.class);
  private static final Duration DURING_AN_OUTAGE = Duration.ofSeconds(1);

  private final String consumer;
  private final EventReader reader;
  private final Work work;
  private final DeadTopics dead;
  private final Catalogue catalogue;
  private final List<Duration> retries;
  private final Traces traces;
  private final Map<TopicPartition, Stop> stops = new ConcurrentHashMap<>();

  PollListener(
      String consumer,
      EventReader reader,
      Work work,
      DeadTopics dead,
      Catalogue catalogue,
      List<Duration> retries,
      Traces traces) {
    this.consumer = consumer;
    this.reader = reader;
    this.work = work;
    this.dead = dead;
    this.catalogue = catalogue;
    this.retries = retries;
    this.traces = traces;
  }

  void forget(Iterable<TopicPartition> partitions) {
    partitions.forEach(stops::remove);
  }

  void handle(List<ConsumerRecord<String, String>> records, Consumer<?, ?> kafka, Pauses pauses) {
    Map<TopicPartition, Stop> earlier = new HashMap<>(stops);
    Map<TopicPartition, Long> next = new LinkedHashMap<>();
    List<Received> alone = new ArrayList<>();
    Map<TenantScope, List<Received>> together = new LinkedHashMap<>();
    for (ConsumerRecord<String, String> record : records) {
      Received received = Received.of(record, catalogue);
      if (tries(received, earlier) > 0) {
        alone.add(received);
      } else {
        together.computeIfAbsent(received.scope(), scope -> new ArrayList<>()).add(received);
      }
      next.put(received.partition(), record.offset() + 1);
    }
    forget(next.keySet());
    alone.forEach(received -> handleAlone(received, tries(received, earlier)));
    together.values().forEach(this::handleTogether);
    finish(next, kafka, pauses);
  }

  private static int tries(Received received, Map<TopicPartition, Stop> earlier) {
    Stop stop = earlier.get(received.partition());
    return stop != null && stop.offset() == received.record().offset() ? stop.tries() : 0;
  }

  private void handleTogether(List<Received> all) {
    List<Received> batch = all.stream().filter(received -> !isBehindAStop(received)).toList();
    if (batch.isEmpty()) {
      return;
    }
    if (batch.size() == 1 || batch.stream().anyMatch(received -> received.refused() != null)) {
      batch.forEach(received -> handleAlone(received, 0));
      return;
    }
    try {
      apply(batch);
    } catch (RuntimeException failure) {
      if (work.isOutage(failure)) {
        LOG.atWarn().addKeyValue("consumer", consumer).log("the reader waits for the database");
        batch.forEach(received -> stop(received, 0, DURING_AN_OUTAGE));
      } else {
        batch.forEach(received -> handleAlone(received, 0));
      }
    }
  }

  private void handleAlone(Received received, int tries) {
    if (isBehindAStop(received)) {
      return;
    }
    try {
      if (received.refused() != null) {
        throw received.refused();
      }
      apply(List.of(received));
    } catch (RuntimeException failure) {
      if (work.isOutage(failure)) {
        LOG.atWarn().addKeyValue("consumer", consumer).log("the reader waits for the database");
        stop(received, tries, DURING_AN_OUTAGE);
      } else {
        failed(received, tries + 1, failure);
      }
    }
  }

  private void apply(List<Received> batch) {
    traces.handling(
        batch.getFirst().record().topic(),
        consumer,
        batch.stream().map(received -> traceparent(received.record())).toList(),
        () -> {
          List<Received> behind = work.apply(consumer, reader, batch);
          if (!behind.isEmpty()) {
            park(behind);
          }
        });
  }

  private void park(List<Received> behind) {
    try {
      List<Received> free = work.parkBehind(consumer, behind, dead.keep(behind));
      LOG.atInfo()
          .addKeyValue("consumer", consumer)
          .log("{} events are parked behind an earlier one", behind.size() - free.size());
      free.forEach(received -> handleAlone(received, 0));
    } catch (org.springframework.kafka.KafkaException away) {
      LOG.atWarn()
          .setCause(away)
          .addKeyValue("consumer", consumer)
          .log("a dead letter cannot be kept now");
      behind.forEach(received -> stop(received, 0, DURING_AN_OUTAGE));
    }
  }

  private void failed(Received received, int tries, RuntimeException failure) {
    if (tries == 1) {
      LOG.atWarn()
          .setCause(failure)
          .addKeyValue("consumer", consumer)
          .addKeyValue("place", received.place())
          .log("an event cannot be handled");
    }
    if (tries <= retries.size() && !(failure instanceof MessageRefused)) {
      stop(received, tries, retries.get(tries - 1));
      return;
    }
    try {
      Map<UUID, Place> places = dead.keep(List.of(received));
      work.park(consumer, received, places, tries, nameOf(failure));
      LOG.atError()
          .addKeyValue("consumer", consumer)
          .addKeyValue("place", received.place())
          .log("the reader gave up, the event is a dead letter now");
    } catch (RuntimeException notKept) {
      LOG.atWarn()
          .setCause(notKept)
          .addKeyValue("consumer", consumer)
          .log("a dead letter cannot be kept now");
      stop(received, tries - 1, DURING_AN_OUTAGE);
    }
  }

  static String nameOf(Throwable failure) {
    if (failure instanceof MessageRefused) {
      return failure.getMessage();
    }
    Throwable root = failure;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getClass().getSimpleName();
  }

  private void finish(Map<TopicPartition, Long> next, Consumer<?, ?> kafka, Pauses pauses) {
    Map<TopicPartition, OffsetAndMetadata> commits = new HashMap<>();
    next.forEach(
        (partition, end) -> {
          Stop stop = stops.get(partition);
          commits.put(partition, new OffsetAndMetadata(stop == null ? end : stop.offset()));
          if (stop != null) {
            kafka.seek(partition, stop.offset());
            pauses.pause(partition, stop.delay());
          }
        });
    try {
      kafka.commitSync(commits);
    } catch (KafkaException notCommitted) {
      LOG.atWarn()
          .addKeyValue("consumer", consumer)
          .log("the place in the topic is not saved, the inbox drops what comes again");
    }
  }

  private boolean isBehindAStop(Received received) {
    Stop stop = stops.get(received.partition());
    return stop != null && stop.offset() <= received.record().offset();
  }

  private void stop(Received received, int tries, Duration delay) {
    if (!isBehindAStop(received)) {
      stops.put(received.partition(), new Stop(received.record().offset(), tries, delay));
    }
  }

  private static String traceparent(ConsumerRecord<String, String> record) {
    Header header = record.headers().lastHeader(Traces.HEADER);
    return header == null || header.value() == null ? null : new String(header.value(), US_ASCII);
  }
}
