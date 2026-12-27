package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.application.ClaimRefStore;
import io.claimbuoy.ledger.application.ClaimRefStore.KnownClaim;
import io.claimbuoy.ledger.application.ClaimRefStore.KnownNumber;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class ClaimRefs implements EventReader {

  private record Line(
      UUID claimLineId,
      UUID chargeLineId,
      int lineNo,
      String code,
      List<String> modifiers,
      long chargeCents,
      Long expectedCents) {}

  private record Created(
      UUID claimId,
      UUID practiceId,
      UUID encounterId,
      UUID patientId,
      UUID payerId,
      int orderNo,
      List<Line> lines) {}

  private record Submitted(UUID claimId, UUID practiceId, int seq, String pcn, String frequency) {}

  private final ClaimRefStore claims;

  ClaimRefs(ClaimRefStore claims) {
    this.claims = claims;
  }

  @Override
  public String name() {
    return "claim-refs";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.claim.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<KnownClaim> created =
        events.stream()
            .filter(event -> event.eventType().equals("ClaimCreated"))
            .map(ClaimRefs::claim)
            .toList();
    if (!created.isEmpty()) {
      claims.keep(created);
    }
    List<KnownNumber> submitted =
        events.stream()
            .filter(event -> event.eventType().equals("ClaimSubmitted"))
            .map(ClaimRefs::number)
            .toList();
    if (!submitted.isEmpty()) {
      claims.keepNumbers(submitted);
    }
  }

  private static KnownClaim claim(Event event) {
    Created claim = event.payload(Created.class);
    return new KnownClaim(
        claim.claimId(),
        claim.practiceId(),
        claim.payerId(),
        claim.encounterId(),
        claim.patientId(),
        claim.orderNo(),
        claim.lines().stream()
            .map(
                line ->
                    new ClaimRefStore.Line(
                        line.claimLineId(),
                        line.chargeLineId(),
                        line.lineNo(),
                        line.code(),
                        Objects.requireNonNullElse(line.modifiers(), List.of()),
                        line.chargeCents(),
                        line.expectedCents()))
            .toList());
  }

  private static KnownNumber number(Event event) {
    Submitted sent = event.payload(Submitted.class);
    return new KnownNumber(
        sent.pcn(), sent.practiceId(), sent.claimId(), sent.seq(), sent.frequency());
  }
}
