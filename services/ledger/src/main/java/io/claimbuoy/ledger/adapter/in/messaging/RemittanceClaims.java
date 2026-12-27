package io.claimbuoy.ledger.adapter.in.messaging;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.PostingStore.StagedClaim;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
class RemittanceClaims implements EventReader {

  private record Entry(UUID id, String reason, String reference, long amountCents) {}

  private record Received(
      UUID remittanceId,
      UUID practiceId,
      UUID payerId,
      String trace,
      LocalDate paymentDate,
      long totalCents,
      int claimCount,
      List<Entry> providerAdjustments) {

    private Payment payment() {
      return new Payment(
          remittanceId,
          practiceId,
          payerId,
          trace,
          paymentDate,
          totalCents,
          claimCount,
          State.STAGING);
    }

    private Stream<ProviderEntry> entries() {
      return providerAdjustments.stream()
          .map(
              one ->
                  new ProviderEntry(
                      one.id(),
                      remittanceId,
                      practiceId,
                      payerId,
                      one.reason(),
                      one.reference(),
                      one.amountCents()));
    }
  }

  private record Completed(UUID remittanceId) {}

  private record Place(UUID remittanceId, UUID practiceId, int position) {}

  private final Postings postings;

  RemittanceClaims(Postings postings) {
    this.postings = postings;
  }

  @Override
  public String name() {
    return "remittance-claims";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.edi.remittance.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<Received> received =
        of(events, "RemittanceReceived").map(event -> event.payload(Received.class)).toList();
    postings.stage(
        received.stream().map(Received::payment).toList(),
        received.stream().flatMap(Received::entries).toList(),
        of(events, "RemittanceClaimReceived").map(RemittanceClaims::staged).toList(),
        of(events, "RemittanceCompleted")
            .map(event -> event.payload(Completed.class).remittanceId())
            .collect(Collectors.toSet()));
  }

  private static Stream<Event> of(List<Event> events, String type) {
    return events.stream().filter(event -> event.eventType().equals(type));
  }

  private static StagedClaim staged(Event event) {
    Place place = event.payload(Place.class);
    return new StagedClaim(
        place.remittanceId(), place.practiceId(), place.position(), event.payload(PaidClaim.class));
  }
}
