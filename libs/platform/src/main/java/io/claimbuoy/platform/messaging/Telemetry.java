package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toMap;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsSpec;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.jdbc.core.simple.JdbcClient;

final class Telemetry implements AutoCloseable {

  private record Count(String name, double value) {}

  private interface Probe {
    Map<String, Double> read() throws ExecutionException, InterruptedException, TimeoutException;
  }

  private static final Logger LOG = LoggerFactory.getLogger(Telemetry.class);
  private static final int PATIENCE_SECONDS = 4;

  private final String service;
  private final JdbcClient database;
  private final Clock clock;
  private final AmqpAdmin rabbit;
  private final List<Catalogue.Queue> queues;
  private final Map<String, Set<String>> topicsOfReaders;
  private final Supplier<Admin> kafkaClient;
  private final MultiGauge oldest;
  private final MultiGauge letters;
  private final MultiGauge jobs;
  private final MultiGauge lag;
  private final Map<String, Double> known = new TreeMap<>();
  private Admin kafka;

  Telemetry(
      String service,
      MeterRegistry metrics,
      JdbcClient database,
      Clock clock,
      AmqpAdmin rabbit,
      List<Catalogue.Queue> queues,
      Map<String, Set<String>> topicsOfReaders,
      Supplier<Admin> kafkaClient) {
    this.service = service;
    this.database = database;
    this.clock = clock;
    this.rabbit = rabbit;
    this.queues = queues;
    this.topicsOfReaders = topicsOfReaders;
    this.kafkaClient = kafkaClient;
    this.oldest = MultiGauge.builder("cb.outbox.oldest").baseUnit("seconds").register(metrics);
    this.letters = deadLetters("message", metrics);
    this.jobs = deadLetters("job", metrics);
    this.lag = MultiGauge.builder("cb.consumer.lag").register(metrics);
  }

  private static MultiGauge deadLetters(String kind, MeterRegistry metrics) {
    return MultiGauge.builder("cb.dead.letter.open").tag("kind", kind).register(metrics);
  }

  synchronized void measure() {
    show(oldest, "channel", "the outbox", this::waitingSeconds);
    show(letters, "source", "the dead letters", this::openLetters);
    show(jobs, "source", "RabbitMQ", this::deadJobs);
    show(lag, "topic", "Kafka", this::unreadEvents);
  }

  private void show(MultiGauge gauge, String label, String name, Probe probe) {
    Map<String, Double> rows = Map.of();
    try {
      rows = probe.read();
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException | RuntimeException away) {
      LOG.atWarn()
          .addKeyValue("measure", name)
          .addKeyValue("failure", away.getClass().getSimpleName())
          .log("a measure cannot be taken now");
    }
    gauge.register(
        rows.entrySet().stream()
            .map(
                row ->
                    MultiGauge.Row.of(
                        Tags.of("service", service, label, row.getKey()), row.getValue()))
            .toList(),
        true);
  }

  private Map<String, Double> waitingSeconds() {
    return database
        .sql(
            """
            select channel.name,
                   coalesce(greatest(extract(epoch from :now - min(outbox.created_at)), 0), 0)
                     as value
              from unnest(array['KAFKA', 'RABBIT']) as channel(name)
              left join outbox on outbox.channel = channel.name and outbox.sent_at is null
                                  and outbox.failed_reason is null
                                  and (outbox.channel = 'RABBIT' or not exists (
                select from outbox failed
                 where failed.destination = outbox.destination
                   and failed.msg_key = outbox.msg_key and failed.seq < outbox.seq
                   and failed.sent_at is null and failed.failed_reason is not null))
             group by channel.name
            """)
        .param("now", Timestamp.from(clock.instant()))
        .query(Count.class)
        .list()
        .stream()
        .collect(toMap(Count::name, Count::value));
  }

  private Map<String, Double> openLetters() {
    Map<String, Double> open =
        database
            .sql(
                """
                select name, count(*) as value
                  from (select source as name from inbox where state = 'PARKED'
                        union all
                        select destination from outbox
                         where sent_at is null and failed_reason is not null) as letters
                 group by name
                 limit 100
                """)
            .query(Count.class)
            .list()
            .stream()
            .collect(toMap(Count::name, Count::value));
    known.replaceAll((source, before) -> 0.0);
    known.putAll(open);
    return Map.copyOf(known);
  }

  private Map<String, Double> deadJobs() {
    return queues.stream().collect(toMap(Catalogue.Queue::name, queue -> messagesIn(queue.dead())));
  }

  private double messagesIn(String queue) {
    QueueInformation information = rabbit.getQueueInfo(queue);
    if (information == null) {
      throw new IllegalStateException("no queue " + queue);
    }
    return information.getMessageCount();
  }

  private Map<String, Double> unreadEvents()
      throws ExecutionException, InterruptedException, TimeoutException {
    if (topicsOfReaders.isEmpty()) {
      return Map.of();
    }
    if (kafka == null) {
      kafka = kafkaClient.get();
    }
    Set<String> topics =
        topicsOfReaders.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
    Map<TopicPartition, OffsetSpec> partitions = new HashMap<>();
    for (TopicDescription topic : answer(kafka.describeTopics(topics).allTopicNames()).values()) {
      topic
          .partitions()
          .forEach(
              partition ->
                  partitions.put(
                      new TopicPartition(topic.name(), partition.partition()),
                      OffsetSpec.latest()));
    }
    Map<TopicPartition, ListOffsetsResultInfo> ends = answer(kafka.listOffsets(partitions).all());
    partitions.replaceAll((partition, latest) -> OffsetSpec.earliest());
    Map<TopicPartition, ListOffsetsResultInfo> starts = answer(kafka.listOffsets(partitions).all());
    Map<String, Map<TopicPartition, OffsetAndMetadata>> read =
        answer(
            kafka
                .listConsumerGroupOffsets(
                    topicsOfReaders.keySet().stream()
                        .collect(
                            toMap(reader -> reader, any -> new ListConsumerGroupOffsetsSpec())))
                .all());
    Map<String, Double> unread = new TreeMap<>();
    topicsOfReaders.forEach(
        (reader, own) ->
            ends.forEach(
                (partition, end) -> {
                  if (own.contains(partition.topic())) {
                    OffsetAndMetadata done = read.get(reader).get(partition);
                    double left =
                        end.offset()
                            - (done == null ? starts.get(partition).offset() : done.offset());
                    unread.merge(partition.topic(), Math.max(left, 0), Double::sum);
                  }
                }));
    return unread;
  }

  private static <T> T answer(KafkaFuture<T> asked)
      throws ExecutionException, InterruptedException, TimeoutException {
    return asked.get(PATIENCE_SECONDS, TimeUnit.SECONDS);
  }

  @Override
  public synchronized void close() {
    if (kafka != null) {
      kafka.close(Duration.ZERO);
    }
  }
}
