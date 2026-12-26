package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.testkit.EventContract;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

record Visits(KafkaTemplate<String, String> kafka, UUID tenant) {

  static final String TOPIC = "cb.billing.encounter.v1";

  String finalized(ChargedVisit visit, UUID patient, Instant at) {
    return event(
        "EncounterFinalized",
        visit,
        at,
        Map.of(
            "encounterId",
            visit.encounter(),
            "practiceId",
            visit.practice(),
            "patientId",
            patient,
            "serviceDate",
            visit.serviceDate(),
            "coverages",
            visit.payer() == null
                ? List.of()
                : List.of(
                    Map.of("order", 1, "coverageId", UUID.randomUUID(), "payerId", visit.payer()),
                    Map.of(
                        "order", 2, "coverageId", UUID.randomUUID(), "payerId", UUID.randomUUID())),
            "lines",
            visit.lines().stream()
                .map(
                    line ->
                        Map.of(
                            "id",
                            line.id(),
                            "code",
                            "ZZ301",
                            "modifiers",
                            List.of(),
                            "units",
                            1,
                            "chargeCents",
                            line.cents()))
                .toList()));
  }

  String voided(ChargedVisit visit, Instant at, Long cents) {
    Map<String, Object> payload =
        new HashMap<>(
            Map.of(
                "encounterId",
                visit.encounter(),
                "practiceId",
                visit.practice(),
                "patientId",
                UUID.randomUUID(),
                "serviceDate",
                visit.serviceDate(),
                "lines",
                visit.lines().isEmpty()
                    ? List.of(UUID.randomUUID())
                    : visit.lines().stream().map(ChargedVisit.ChargedLine::id).toList()));
    if (cents != null) {
      payload.put("chargeCents", cents);
    }
    return event("EncounterVoided", visit, at, payload);
  }

  private String event(String type, ChargedVisit visit, Instant at, Map<String, Object> payload) {
    return JsonMapper.shared()
        .writeValueAsString(
            Map.of(
                "eventId",
                UUID.randomUUID(),
                "eventType",
                type,
                "schemaVersion",
                1,
                "occurredAt",
                at,
                "tenantId",
                tenant,
                "practiceId",
                visit.practice(),
                "payload",
                payload));
  }

  void send(ChargedVisit visit, String... events) {
    for (String event : events) {
      assertThat(EventContract.faults(TOPIC, event)).isEmpty();
      kafka.send(
          TOPIC,
          Math.floorMod(visit.encounter().hashCode(), 6),
          tenant + ":" + visit.encounter(),
          event);
    }
    kafka.flush();
  }
}
