package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.EncounterEvents;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

@Component
class EncounterMessages implements EncounterEvents {

  private static final String TOPIC = "cb.billing.encounter.v1";

  record Payer(int order, UUID coverageId, UUID payerId) {}

  record Line(UUID id, String code, List<String> modifiers, int units, long chargeCents) {}

  record EncounterFinalized(
      UUID encounterId,
      UUID practiceId,
      UUID patientId,
      LocalDate serviceDate,
      List<Payer> coverages,
      Long estimateCents,
      List<Line> lines) {}

  private record EncounterVoided(
      UUID encounterId,
      UUID practiceId,
      UUID patientId,
      LocalDate serviceDate,
      List<UUID> lines,
      long chargeCents) {}

  private final Outbox outbox;

  EncounterMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void finalized(Encounter encounter, List<Coverage> coverages, Long estimateCents) {
    publish("EncounterFinalized", encounter, payload(encounter, coverages, estimateCents));
  }

  @Override
  public void voided(Encounter encounter) {
    publish(
        "EncounterVoided",
        encounter,
        new EncounterVoided(
            encounter.id(),
            encounter.practiceId(),
            encounter.patientId(),
            encounter.charges().serviceDate(),
            encounter.lines().stream().map(Encounter.KeptLine::id).toList(),
            encounter.charges().cents()));
  }

  static EncounterFinalized payload(
      Encounter encounter, List<Coverage> coverages, Long estimateCents) {
    return new EncounterFinalized(
        encounter.id(),
        encounter.practiceId(),
        encounter.patientId(),
        encounter.charges().serviceDate(),
        coverages.stream()
            .map(one -> new Payer(one.terms().order(), one.id(), one.terms().payerId()))
            .toList(),
        estimateCents,
        IntStream.range(0, encounter.lines().size()).mapToObj(at -> line(encounter, at)).toList());
  }

  private void publish(String type, Encounter encounter, Object payload) {
    outbox.publish(
        List.of(new Message(TOPIC, type, encounter.id(), encounter.practiceId(), payload)));
  }

  private static Line line(Encounter encounter, int at) {
    WantedLine line = encounter.charges().lines().get(at);
    return new Line(
        encounter.lines().get(at).id(),
        line.code(),
        line.modifiers(),
        line.units(),
        line.chargeCents());
  }
}
