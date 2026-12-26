package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.ledger.application.Charges.Finalized;
import io.claimbuoy.ledger.application.Charges.Voided;
import io.claimbuoy.ledger.domain.ChargedVisit.ChargedLine;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class VisitCharges implements EventReader {

  private record Coverage(UUID payerId) {}

  private record Line(UUID id, long chargeCents) {}

  private record FinalVisit(
      UUID encounterId,
      UUID practiceId,
      UUID patientId,
      LocalDate serviceDate,
      List<Coverage> coverages,
      List<Line> lines) {}

  private record VoidVisit(UUID encounterId, UUID practiceId, Long chargeCents) {}

  private final Charges charges;

  VisitCharges(Charges charges) {
    this.charges = charges;
  }

  @Override
  public String name() {
    return "visit-charges";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.encounter.v1");
  }

  @Override
  public void apply(List<Event> events) {
    charges.post(
        events.stream()
            .filter(event -> event.eventType().equals("EncounterFinalized"))
            .map(VisitCharges::finalized)
            .toList());
    charges.takeBack(
        events.stream()
            .filter(event -> event.eventType().equals("EncounterVoided"))
            .filter(event -> !isFree(event))
            .map(VisitCharges::voided)
            .toList());
  }

  private static boolean isFree(Event event) {
    Long cents = event.payload(VoidVisit.class).chargeCents();
    return cents != null && cents == 0;
  }

  private static Finalized finalized(Event event) {
    FinalVisit visit = event.payload(FinalVisit.class);
    return new Finalized(
        visit.encounterId(),
        visit.practiceId(),
        visit.patientId(),
        visit.coverages().isEmpty() ? null : visit.coverages().getFirst().payerId(),
        visit.serviceDate(),
        visit.lines().stream().map(line -> new ChargedLine(line.id(), line.chargeCents())).toList(),
        event.occurredAt());
  }

  private static Voided voided(Event event) {
    VoidVisit visit = event.payload(VoidVisit.class);
    return new Voided(visit.encounterId(), visit.practiceId(), event.occurredAt());
  }
}
