package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.CHECKS;
import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TenantInEventIT extends MessagingTest {

  @Test
  void foreignTenantIsParked() {
    UUID entity = UUID.randomUUID();
    Event event = event(Effects.TENANT, 1, ProbeApplication.NOTED, entity);

    send(FACTS, Effects.OTHER_TENANT + ":" + entity, event);

    awaitState("facts", event.eventId(), "PARKED");
    assertThat(effects.tries(event.eventId())).isEmpty();
  }

  @Test
  void unknownVersionAndTypeAreParkedAtOnce() {
    UUID entity = UUID.randomUUID();
    Event version = event(Effects.TENANT, 2, ProbeApplication.NOTED, entity);
    Event type = event(Effects.TENANT, 1, "FactForgotten", UUID.randomUUID());

    send(FACTS, version);
    send(FACTS, type);

    awaitState("facts", version.eventId(), "PARKED");
    awaitState("facts", type.eventId(), "PARKED");
    assertThat(effects.tries(version.eventId())).isEmpty();
  }

  @Test
  void aRecordThatIsNoEventBlocksNobody() {
    UUID entity = UUID.randomUUID();

    kafkaTemplate.send(FACTS, Effects.TENANT + ":" + entity, "{ this is no event").join();
    UUID free = UUID.randomUUID();
    publish(List.of(Effects.message(FACTS, entity, 1, 0), Effects.message(FACTS, free, 1, 0)));

    awaitNumbers(free, 1);
    awaitNumbers(entity, 1);
  }

  @Test
  void keysAndTypesNobodyExpectsBlockNobody() {
    Event strange = event(Effects.TENANT, 1, "Quentin\u0000Marlowe", UUID.randomUUID());
    Event after = event(Effects.TENANT, 1, ProbeApplication.NOTED, UUID.randomUUID());
    String text = Event.JSON.writeValueAsString(strange);

    kafkaTemplate.send(FACTS, 0, keyOf(strange), text).join();
    kafkaTemplate.send(FACTS, 0, "a\u0000b", "no event").join();
    kafkaTemplate.send(FACTS, 0, "k".repeat(9000), "no event").join();
    kafkaTemplate.send(FACTS, 0, keyOf(after), Event.JSON.writeValueAsString(after)).join();

    awaitNumbers(UUID.fromString(after.payload().path("entity").asString()), 1);
    awaitState("facts", strange.eventId(), "PARKED");
    assertThat(letters.list(null, 100, null).items())
        .filteredOn(letter -> strange.eventId().equals(letter.messageId()))
        .singleElement()
        .satisfies(letter -> assertThat(letter.type()).isNull());
  }

  private static String keyOf(Event event) {
    return event.tenantId() + ":" + event.payload().path("entity").asString();
  }

  @Test
  void theSystemTenantStaysOnItsOwnTopics() {
    Event onFacts = event(TenantScope.SYSTEM, 1, ProbeApplication.NOTED, UUID.randomUUID());
    Event onChecks = event(Effects.TENANT, 1, ProbeApplication.NOTED, UUID.randomUUID());

    send(FACTS, onFacts);
    send(CHECKS, onChecks);

    awaitState("checks", onChecks.eventId(), "PARKED");
    await()
        .atMost(PATIENCE)
        .until(() -> stateIn(TenantScope.SYSTEM, onFacts.eventId()).equals("PARKED"));
    assertThat(effects.tries(onFacts.eventId())).isEmpty();
    assertThat(effects.tries(onChecks.eventId())).isEmpty();
  }

  @Test
  void theOutboxRefusesTheSameMixUp() {
    List<Message> check = List.of(Effects.message(CHECKS, UUID.randomUUID(), 1, 0));
    List<Message> fact = List.of(Effects.message(FACTS, UUID.randomUUID(), 1, 0));

    assertThatThrownBy(() -> publish(check)).isInstanceOf(MessageRefused.class);
    assertThatThrownBy(() -> publishIn(TenantScope.SYSTEM, fact))
        .isInstanceOf(MessageRefused.class);
    assertThat(publishIn(TenantScope.SYSTEM, check)).hasSize(1);
  }

  private String stateIn(UUID tenant, UUID event) {
    return effects.in(
        tenant,
        () ->
            database
                .sql("select state from inbox where event_id = ?")
                .param(event)
                .query(String.class)
                .optional()
                .orElse(""));
  }

  private void send(String topic, Event event) {
    send(topic, keyOf(event), event);
  }

  private void send(String topic, String key, Event event) {
    kafkaTemplate.send(topic, key, Event.JSON.writeValueAsString(event)).join();
  }

  static Event event(UUID tenant, int version, String type, UUID entity) {
    return new Event(
        UUID.randomUUID(),
        type,
        version,
        Instant.now(),
        tenant,
        null,
        null,
        null,
        Event.JSON.valueToTree(Map.of("entity", entity, "number", 1, "failures", 0)));
  }
}
