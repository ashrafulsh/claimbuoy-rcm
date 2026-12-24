package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.testkit.RoundTrips;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ConsumerPollIT extends MessagingTest {

  private static final TopicPartition PLACE = new TopicPartition(FACTS, 0);
  private static final int POLL = 500;
  private static final int KEYS = 10;
  private static final int NEVER_WORKS = 1000;

  @Autowired private RoundTrips trips;
  @Autowired private Work work;
  @Autowired private DeadTopics dead;
  @Autowired private Catalogue catalogue;
  @Autowired private Traces traces;

  private final String reader = "poll-" + UUID.randomUUID();
  private final List<UUID> keys =
      IntStream.range(0, KEYS).mapToObj(key -> UUID.randomUUID()).toList();

  @Test
  void oneAndFiveHundredNeedTheSameRoundTrips() {
    PollListener listener = listener();

    int one = trips.during(() -> deliver(listener, records(0, 1)));
    int full = trips.during(() -> deliver(listener, records(1, POLL)));

    assertThat(full).as(String.join("\n", trips.seen())).isEqualTo(one).isEqualTo(2);
    assertThat(effects.count(reader)).isEqualTo(POLL + 1L);
  }

  @Test
  void oneBadMessageInTheMiddleCostsOnlyItself() {
    List<ConsumerRecord<String, String>> all = new ArrayList<>(records(0, POLL));
    UUID bad = UUID.randomUUID();
    all.set(POLL / 2, record(POLL / 2, bad, 0, NEVER_WORKS));

    deliver(listener(), all);

    assertThat(effects.count(reader)).isEqualTo(POLL - 1L);
    assertThat(parked()).isEqualTo(1);
    for (UUID key : keys) {
      assertThat(effects.numbers(reader, key)).isSorted().hasSizeGreaterThanOrEqualTo(49);
    }
  }

  @Test
  void whatWasSeenBeforeIsLeftOut() {
    List<ConsumerRecord<String, String>> all = records(0, POLL);
    PollListener listener = listener();
    deliver(listener, all.subList(0, 100));
    assertThat(effects.count(reader)).isEqualTo(100);

    deliver(listener, all);

    assertThat(effects.count(reader)).isEqualTo(POLL);
  }

  private PollListener listener() {
    EventReader counted =
        new EventReader() {
          @Override
          public String name() {
            return reader;
          }

          @Override
          public Set<String> topics() {
            return Set.of(FACTS);
          }

          @Override
          public void apply(List<Event> events) {
            effects.record(reader, events);
          }
        };
    List<Duration> atOnce = List.of(Duration.ZERO, Duration.ZERO, Duration.ZERO);
    return new PollListener(reader, counted, work, dead, catalogue, atOnce, traces);
  }

  private static void deliver(PollListener listener, List<ConsumerRecord<String, String>> all) {
    long first = all.getFirst().offset();
    long end = all.getLast().offset() + 1;
    try (MockConsumer<String, String> client = new MockConsumer<>("earliest")) {
      client.assign(List.of(PLACE));
      long next = first;
      while (next < end) {
        listener.handle(
            all.subList((int) (next - first), all.size()), client, (partition, delay) -> {});
        next = client.committed(Set.of(PLACE)).get(PLACE).offset();
      }
    }
  }

  private List<ConsumerRecord<String, String>> records(int from, int count) {
    return IntStream.range(from, from + count)
        .mapToObj(number -> record(number, keys.get(number % KEYS), number, 0))
        .toList();
  }

  private static ConsumerRecord<String, String> record(
      long offset, UUID entity, int number, int failures) {
    Event event =
        new Event(
            UUID.nameUUIDFromBytes((entity + "/" + number).getBytes(UTF_8)),
            ProbeApplication.NOTED,
            Event.VERSION,
            Instant.now(),
            Effects.TENANT,
            null,
            null,
            null,
            Event.JSON.valueToTree(
                Map.of("entity", entity, "number", number, "failures", failures)));
    return new ConsumerRecord<>(
        FACTS, 0, offset, Effects.TENANT + ":" + entity, Event.JSON.writeValueAsString(event));
  }

  private long parked() {
    return effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("select count(*) from inbox where consumer = ? and state = 'PARKED'")
                .param(reader)
                .query(Long.class)
                .single());
  }
}
