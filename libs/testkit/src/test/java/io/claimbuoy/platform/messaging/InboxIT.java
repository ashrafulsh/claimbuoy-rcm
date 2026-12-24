package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.LocalService;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.web.ErrorResponseException;

class InboxIT extends MessagingTest {

  private static final String FACTS_READER = "facts";
  private static final int NEVER_WORKS = 1000;
  private static final int TRIES = 4;

  @Test
  void duplicateHasOneEffect() {
    UUID entity = UUID.randomUUID();
    UUID event = publish(List.of(Effects.message(FACTS, entity, 1, 0))).getFirst();
    awaitNumbers(entity, 1);

    ProducerRecord<String, String> again = recordOf(event);
    IntStream.range(0, 3).forEach(copy -> kafkaTemplate.send(again).join());
    publish(List.of(Effects.message(FACTS, entity, 2, 0)));

    awaitNumbers(entity, 1, 2);
    assertThat(effects.tries(event)).hasSize(1);
  }

  @Test
  void aShortFailureIsTriedAgainInPlace() {
    UUID entity = UUID.randomUUID();
    List<UUID> events =
        publish(
            List.of(
                Effects.message(FACTS, entity, 1, TRIES - 1),
                Effects.message(FACTS, entity, 2, 0)));

    awaitNumbers(entity, 1, 2);

    assertThat(effects.tries(events.getFirst())).hasSize(TRIES);
    assertThat(stateOf(FACTS_READER, events.getFirst())).isEqualTo("DONE");
  }

  @Test
  void parkedKeyBlocksOnlyItself() {
    UUID blocked = UUID.randomUUID();
    UUID free = UUID.randomUUID();
    List<UUID> events =
        publish(
            List.of(
                Effects.message(FACTS, blocked, 1, NEVER_WORKS),
                Effects.message(FACTS, blocked, 2, 0),
                Effects.message(FACTS, free, 1, 0)));

    awaitNumbers(free, 1);
    awaitState(FACTS_READER, events.get(1), "PARKED");

    assertThat(stateOf(FACTS_READER, events.get(0))).isEqualTo("PARKED");
    assertThat(effects.tries(events.get(0))).hasSizeBetween(TRIES, TRIES + 1);
    assertThat(effects.numbers(FACTS_READER, blocked)).isEmpty();
  }

  @Test
  void replayKeepsOrder() {
    UUID entity = UUID.randomUUID();
    List<UUID> events =
        publish(
            List.of(
                Effects.message(FACTS, entity, 1, TRIES + 1),
                Effects.message(FACTS, entity, 2, 0),
                Effects.message(FACTS, entity, 3, 0)));
    awaitState(FACTS_READER, events.getLast(), "PARKED");

    CompletableFuture<Void> later =
        CompletableFuture.runAsync(
            () ->
                IntStream.range(4, 24)
                    .forEach(
                        number -> publish(List.of(Effects.message(FACTS, entity, number, 0)))));
    replay(events.getFirst());
    replayIfStillParked(events.getLast());
    later.join();

    await()
        .atMost(PATIENCE)
        .untilAsserted(
            () -> {
              firstParked(entity).ifPresent(this::replayIfStillParked);
              assertThat(effects.numbers(FACTS_READER, entity)).hasSize(23);
            });
    awaitNumbers(entity, IntStream.range(1, 24).boxed().toArray(Integer[]::new));
    assertThat(stateOf(FACTS_READER, events.getFirst())).isEqualTo("REPLAYED");
  }

  @Test
  void aReplayThatFailsAgainKeepsTheKeyParked() {
    UUID entity = UUID.randomUUID();
    List<UUID> events =
        publish(
            List.of(
                Effects.message(FACTS, entity, 1, NEVER_WORKS),
                Effects.message(FACTS, entity, 2, 0)));
    awaitState(FACTS_READER, events.getLast(), "PARKED");
    int before = effects.tries(events.getFirst()).size();

    replay(events.getFirst());

    await().atMost(PATIENCE).until(() -> effects.tries(events.getFirst()).size() == before + 1);
    pause(Duration.ofSeconds(1));
    assertThat(events)
        .allSatisfy(event -> assertThat(stateOf(FACTS_READER, event)).isEqualTo("PARKED"));
    assertThat(effects.numbers(FACTS_READER, entity)).isEmpty();
  }

  @Test
  void whileTheDatabaseIsAwayNothingIsParked() {
    UUID entity = UUID.randomUUID();
    publish(List.of(Effects.message(FACTS, entity, 1, 0)));
    awaitNumbers(entity, 1);
    relays.stop();
    UUID event = publish(List.of(Effects.message(FACTS, entity, 2, 0))).getFirst();
    ProducerRecord<String, String> record = recordOf(event);

    LocalService.POSTGRES.pause();
    kafkaTemplate.send(record).join();
    pause(Duration.ofSeconds(8));
    LocalService.POSTGRES.resume();

    awaitNumbers(entity, 1, 2);
    assertThat(stateOf(FACTS_READER, event)).isEqualTo("DONE");
  }

  private void replayIfStillParked(UUID event) {
    try {
      replay(event);
    } catch (ErrorResponseException gone) {
      assertThat(gone.getBody().getType()).hasToString("urn:claimbuoy:problem:dead-letter-gone");
    }
  }

  private void replay(UUID event) {
    TenantContext.run(
        TenantScope.system(null), () -> letters.replay("event:ledger.facts:" + event));
  }
}
