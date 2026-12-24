package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.ELSEWHERE;
import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static io.claimbuoy.platform.messaging.ProbeApplication.LOST;
import static io.claimbuoy.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.testkit.LocalService;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;

class RelayIT extends MessagingTest {

  @Autowired private KafkaBroker kafka;
  @Autowired private RabbitBroker rabbit;
  @Autowired private AmqpAdmin queues;
  @Autowired private KafkaAdmin admin;
  @Autowired private ConsumerFactory<String, String> consumers;

  @Test
  void onlyOneInstanceSends() throws SQLException {
    Relays second = new Relays(List.of(new Relay(connections, kafka)));
    second.start();
    List<UUID> entities = Stream.generate(UUID::randomUUID).limit(10).toList();
    List<UUID> events =
        publish(
            IntStream.range(0, 100)
                .boxed()
                .flatMap(
                    number ->
                        entities.stream().map(entity -> Effects.message(FACTS, entity, number, 0)))
                .toList());

    try {
      awaitSent(events, PATIENCE);
      try (Connection third = connections.open()) {
        assertThat(new Relay(connections, kafka).takesTheLead(third)).isFalse();
      }
    } finally {
      second.stop();
    }

    List<Event> stored = stored(events);
    assertThat(stored).hasSize(1000);
    for (UUID entity : entities) {
      assertThat(
              stored.stream()
                  .filter(
                      event -> event.payload().path("entity").asString().equals(entity.toString()))
                  .map(event -> event.payload(Effects.Fact.class).number()))
          .containsExactlyElementsOf(IntStream.range(0, 100).boxed().toList());
    }
  }

  @Test
  void resendsAfterCrashBetweenSendAndMark() throws SQLException {
    relays.stop();
    UUID entity = UUID.randomUUID();
    List<UUID> events = publish(Effects.numbered(FACTS, entity, 1));
    Broker dies =
        broker(
            rows -> {
              assertThat(kafka.send(rows).sent()).hasSize(rows.size());
              throw new IllegalStateException("killed after the send");
            });

    try (Connection connection = connections.open()) {
      assertThatThrownBy(() -> new Relay(connections, dies).relayOnce(connection))
          .hasMessage("killed after the send");
    }
    assertThat(waiting(events)).isEqualTo(1);
    relays.start();
    awaitSent(events, PATIENCE);

    assertThat(stored(events)).hasSize(2);
    await().atMost(PATIENCE).until(() -> !effects.numbers("facts", entity).isEmpty());
    await()
        .during(Duration.ofSeconds(1))
        .atMost(PATIENCE)
        .until(() -> effects.numbers("facts", entity).size() == 1);
  }

  @Test
  void oneBrokerDownOtherGoesOn() {
    LocalService.RABBIT.pause();
    List<UUID> jobs = enqueue(Effects.numbered(WORK, UUID.randomUUID(), 1000));
    List<UUID> events = publish(Effects.numbered(FACTS, UUID.randomUUID(), 100));

    awaitSent(events, Duration.ofSeconds(1));

    assertThat(waiting(jobs)).isEqualTo(1000);
    LocalService.RABBIT.resume();
    awaitSent(jobs, Duration.ofSeconds(60));
  }

  @Test
  void kafkaAwayDoesNotHoldRabbitBack() {
    LocalService.KAFKA.pause();
    List<UUID> events = publish(Effects.numbered(FACTS, UUID.randomUUID(), 1000));
    List<UUID> jobs = enqueue(Effects.numbered(WORK, UUID.randomUUID(), 100));

    awaitSent(jobs, Duration.ofSeconds(1));

    assertThat(waiting(events)).isEqualTo(1000);
    LocalService.KAFKA.resume();
    awaitSent(events, Duration.ofSeconds(60));
  }

  @Test
  void rowThatCannotBeSentHoldsOnlyItsKey() {
    UUID blocked = UUID.randomUUID();
    Message tooLarge =
        new Message(
            FACTS, ProbeApplication.NOTED, blocked, null, Map.of("text", "x".repeat(1024 * 1024)));
    List<UUID> held =
        publish(
            List.of(
                Effects.message(FACTS, blocked, 1, 0),
                tooLarge,
                Effects.message(FACTS, blocked, 2, 0)));
    List<UUID> others = publish(Effects.numbered(FACTS, UUID.randomUUID(), 5));

    awaitSent(others, Duration.ofSeconds(5));
    await().atMost(Duration.ofSeconds(30)).until(() -> failedReason(held.get(1)) != null);

    assertThat(failedReason(held.get(1))).isEqualTo("too large");
    assertThat(waiting(held)).isEqualTo(2);
    awaitSent(publish(Effects.numbered(FACTS, UUID.randomUUID(), 5)), Duration.ofSeconds(5));
    assertThat(effects.numbers("facts", blocked)).containsExactly(1);
  }

  @Test
  void aTopicThatWasLostIsMadeAgain() throws Exception {
    try (Admin client = Admin.create(admin.getConfigurationProperties())) {
      client.deleteTopics(List.of(LOST)).all().get();
    }

    awaitSent(
        publish(List.of(Effects.message(LOST, UUID.randomUUID(), 1, 0))), Duration.ofSeconds(40));
  }

  @Test
  void aStoppedTopicLeavesRoomForTheOthers() throws SQLException {
    relays.stop();
    publish(Effects.numbered(LOST, UUID.randomUUID(), Relay.BATCH));
    List<UUID> others = publish(Effects.numbered(FACTS, UUID.randomUUID(), 5));
    Broker withoutOneTopic =
        broker(
            rows -> {
              List<Broker.Row> open =
                  rows.stream().filter(row -> !row.destination().equals(LOST)).toList();
              Broker.Answers answers = kafka.send(open);
              if (open.size() < rows.size()) {
                answers.stopped().add(LOST);
              }
              return answers;
            });

    try (Connection connection = connections.open()) {
      Relay relay = new Relay(connections, withoutOneTopic);
      relay.relayOnce(connection);
      relay.relayOnce(connection);
    }

    assertThat(waiting(others)).isZero();
  }

  @Test
  void aMissingTopicIsNamedAndTheOthersGoOn() throws Exception {
    relays.stop();
    try (Admin client = Admin.create(admin.getConfigurationProperties())) {
      client.deleteTopics(List.of(LOST)).all().get();
    }
    List<UUID> lost = publish(Effects.numbered(LOST, UUID.randomUUID(), 1));
    List<UUID> others = publish(Effects.numbered(FACTS, UUID.randomUUID(), 1));
    List<Broker.Answers> given = new ArrayList<>();

    try (Connection connection = connections.open()) {
      new Relay(connections, broker(rows -> remembered(given, kafka.send(rows))))
          .relayOnce(connection);
    }

    assertThat(given.getFirst().stopped()).containsExactly(LOST);
    assertThat(waiting(others)).isZero();
    assertThat(waiting(lost)).isEqualTo(1);
    relays.start();
    awaitSent(lost, Duration.ofSeconds(40));
  }

  private static Broker.Answers remembered(List<Broker.Answers> given, Broker.Answers answers) {
    given.add(answers);
    return answers;
  }

  @Test
  void aQueueNobodyMadeYetKeepsItsJobsWaiting() throws SQLException {
    relays.stop();
    queues.deleteQueue(ELSEWHERE);
    List<UUID> early = enqueue(Effects.numbered(ELSEWHERE, UUID.randomUUID(), 1));
    List<UUID> others = enqueue(Effects.numbered(WORK, UUID.randomUUID(), 5));

    try (Connection connection = connections.open()) {
      new Relay(connections, rabbit).relayOnce(connection);
    }

    assertThat(waiting(others)).isZero();
    assertThat(waiting(early)).isEqualTo(1);
    assertThat(tries(early.getFirst())).isZero();
    Queue made = QueueBuilder.durable(ELSEWHERE).quorum().build();
    queues.declareQueue(made);
    queues.declareBinding(
        BindingBuilder.bind(made).to(new TopicExchange(Topology.WORK)).with(ELSEWHERE));
    relays.start();
    awaitSent(early, PATIENCE);
  }

  private int tries(UUID message) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("select attempts from outbox where id = ?")
                .param(message)
                .query(Integer.class)
                .single());
  }

  private String failedReason(UUID event) {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("select coalesce(failed_reason, '') from outbox where id = ?")
                .param(event)
                .query(String.class)
                .single()
                .transform(reason -> reason.isEmpty() ? null : reason));
  }

  private List<Event> stored(List<UUID> wanted) {
    List<Event> found = new ArrayList<>();
    try (Consumer<String, String> reader = consumers.createConsumer("probe-reader", null)) {
      List<TopicPartition> partitions =
          reader.partitionsFor(FACTS).stream()
              .map(partition -> new TopicPartition(FACTS, partition.partition()))
              .toList();
      reader.assign(partitions);
      reader.seekToBeginning(partitions);
      var ends = reader.endOffsets(partitions);
      while (partitions.stream().anyMatch(place -> reader.position(place) < ends.get(place))) {
        for (ConsumerRecord<String, String> record : reader.poll(Duration.ofMillis(200))) {
          if (wanted.stream().anyMatch(id -> record.value().contains(id.toString()))) {
            found.add(Event.read(record.value()));
          }
        }
      }
    }
    return found;
  }

  static Broker broker(Function<List<Broker.Row>, Broker.Answers> sending) {
    return new Broker() {
      @Override
      public String channel() {
        return KafkaBroker.CHANNEL;
      }

      @Override
      public Answers send(List<Row> rows) {
        return sending.apply(rows);
      }

      @Override
      public void repair() {}
    };
  }
}
