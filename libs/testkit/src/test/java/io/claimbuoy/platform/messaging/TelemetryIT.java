package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static io.claimbuoy.platform.messaging.ProbeApplication.NOTED;
import static io.claimbuoy.platform.messaging.ProbeApplication.WORK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.LocalService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TelemetryIT extends MessagingTest {

  private static final int NEVER_WORKS = 1000;

  @Autowired private Telemetry telemetry;
  @Autowired private MeterRegistry metrics;
  @Autowired private EventReaders readers;

  @AfterEach
  void readAgain() {
    if (!readers.isRunning()) {
      readers.start();
    }
  }

  @Test
  void theOldestWaitingMessageGivesTheAge() {
    relays.stop();
    List<UUID> waiting = publish(Effects.numbered(FACTS, UUID.randomUUID(), 1));
    pause(Duration.ofSeconds(2));

    assertThat(measured("cb.outbox.oldest", "channel", "KAFKA")).isBetween(2.0, 60.0);

    relays.start();
    awaitSent(waiting, PATIENCE);
    assertThat(measured("cb.outbox.oldest", "channel", "KAFKA")).isZero();
  }

  @Test
  void aMessageBehindARefusedOneHasNoAge() {
    UUID entity = UUID.randomUUID();
    Message tooLarge =
        new Message(FACTS, NOTED, entity, null, Map.of("text", "x".repeat(1024 * 1024)));
    UUID refused = publish(List.of(tooLarge, Effects.message(FACTS, entity, 1, 0))).getFirst();
    double open = measured("cb.dead.letter.open", "source", FACTS);
    await()
        .atMost(Duration.ofSeconds(30))
        .until(() -> measured("cb.dead.letter.open", "source", FACTS) == open + 1);

    assertThat(measured("cb.outbox.oldest", "channel", "KAFKA")).isZero();
    discard("unsent:" + refused);
  }

  @Test
  void measuringGivesItsConnectionsBack() {
    telemetry.measure();
    long before = connectionsOfTheRelayRole();

    for (int round = 0; round < 20; round++) {
      telemetry.measure();
    }

    assertThat(connectionsOfTheRelayRole()).isLessThan(before + 10);
  }

  @Test
  void openDeadLettersAreCountedAndGoBackToZero() {
    UUID event =
        publish(List.of(Effects.message(FACTS, UUID.randomUUID(), 1, NEVER_WORKS))).getFirst();
    awaitState("facts", event, "PARKED");
    double open = measured("cb.dead.letter.open", "source", FACTS);
    assertThat(open).isPositive();

    discard("event:ledger.facts:" + event);

    assertThat(measured("cb.dead.letter.open", "source", FACTS)).isEqualTo(open - 1);
  }

  @Test
  void aSourceWithoutLettersFallsToZeroInsteadOfVanishing() {
    UUID event = UUID.randomUUID();
    String source = "cb.probe." + event;
    changeInbox(
        """
        insert into inbox (source, event_id, consumer, tenant_id, parked_key, state, received_at,
                           kept_partition, kept_offset)
        values (?, ?, 'ledger.gone', ?, 'gone', 'PARKED', now(), 0, 0)
        """,
        source,
        event,
        Effects.TENANT);
    assertThat(measured("cb.dead.letter.open", "source", source)).isEqualTo(1);

    changeInbox(
        "update inbox set state = 'DISCARDED' where source = ? and event_id = ?", source, event);

    assertThat(measured("cb.dead.letter.open", "source", source)).isZero();
  }

  @Test
  void deadJobsAreCounted() {
    double before = measured("cb.dead.letter.open", "source", WORK);
    enqueue(List.of(Effects.message(WORK, UUID.randomUUID(), 1, NEVER_WORKS)));

    await()
        .atMost(Duration.ofSeconds(40))
        .until(() -> measured("cb.dead.letter.open", "source", WORK) == before + 1);
  }

  @Test
  void unreadEventsAreTheLagOfTheTopic() {
    readers.stop();
    double before = measured("cb.consumer.lag", "topic", FACTS);

    awaitSent(publish(Effects.numbered(FACTS, UUID.randomUUID(), 30)), PATIENCE);

    assertThat(measured("cb.consumer.lag", "topic", FACTS)).isEqualTo(before + 30);
    readers.start();
    await().atMost(PATIENCE).until(() -> measured("cb.consumer.lag", "topic", FACTS) == 0);
  }

  @Test
  void aBrokerThatIsAwayHasNoNumberInsteadOfAWrongOne() {
    measured("cb.consumer.lag", "topic", FACTS);
    LocalService.KAFKA.pause();

    telemetry.measure();

    assertThat(metrics.find("cb.consumer.lag").gauges()).isEmpty();
    assertThat(metrics.find("cb.outbox.oldest").gauges()).hasSize(2);
  }

  private long connectionsOfTheRelayRole() {
    return database
        .sql("select count(*) from pg_stat_activity where usename = 'ledger_relay'")
        .query(Long.class)
        .single();
  }

  private void changeInbox(String change, Object... values) {
    effects.in(Effects.TENANT, () -> database.sql(change).params(values).update());
  }

  private double measured(String name, String label, String value) {
    telemetry.measure();
    Gauge gauge = metrics.find(name).tag("service", "ledger").tag(label, value).gauge();
    assertThat(gauge).as("%s %s", name, value).isNotNull();
    return gauge.value();
  }

  private void discard(String letter) {
    TenantContext.run(
        TenantScope.system(null), () -> letters.discard(letter, "It cannot be sent at all."));
  }
}
