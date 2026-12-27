package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.ClaimEvents;
import io.claimbuoy.billing.application.ClaimStore.Added;
import io.claimbuoy.billing.application.ClaimStore.Batch;
import io.claimbuoy.billing.application.ClaimStore.Moved;
import io.claimbuoy.billing.application.ClaimStore.NewClaim;
import io.claimbuoy.billing.application.ClaimStore.Try;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

@Component
class ClaimMessages implements ClaimEvents {

  private static final String TOPIC = "cb.billing.claim.v1";

  private record Line(
      UUID claimLineId,
      UUID chargeLineId,
      int lineNo,
      String code,
      List<String> modifiers,
      long chargeCents,
      Long expectedCents) {}

  private record ClaimCreated(
      UUID claimId,
      UUID practiceId,
      UUID encounterId,
      UUID patientId,
      UUID coverageId,
      UUID payerId,
      int orderNo,
      LocalDate serviceDate,
      long chargeCents,
      Long expectedCents,
      List<Line> lines) {}

  private record ClaimStateChanged(
      UUID claimId,
      UUID practiceId,
      UUID encounterId,
      ClaimState from,
      ClaimState to,
      Instant at) {}

  private record ClaimSubmitted(
      UUID claimId,
      UUID practiceId,
      UUID submissionId,
      UUID batchId,
      int seq,
      String pcn,
      String frequency,
      Instant at) {}

  private record SendBatch(UUID batchId, UUID practiceId, UUID payerId) {}

  private final Outbox outbox;

  ClaimMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void created(Added added, NewClaim claim) {
    Encounter visit = claim.visit();
    outbox.publish(
        List.of(
            new Message(
                TOPIC,
                "ClaimCreated",
                added.id(),
                visit.practiceId(),
                new ClaimCreated(
                    added.id(),
                    visit.practiceId(),
                    visit.id(),
                    visit.patientId(),
                    claim.coverage(),
                    claim.payer(),
                    1,
                    visit.charges().serviceDate(),
                    visit.charges().cents(),
                    claim.expectedCents(),
                    IntStream.range(0, added.lines().size())
                        .mapToObj(
                            at ->
                                new Line(
                                    added.lines().get(at),
                                    visit.lines().get(at).id(),
                                    at + 1,
                                    visit.charges().lines().get(at).code(),
                                    visit.charges().lines().get(at).modifiers(),
                                    visit.charges().lines().get(at).chargeCents(),
                                    claim.prices().get(at).expectedCents()))
                        .toList()))));
  }

  @Override
  public void moved(List<Moved> moves, Instant at) {
    outbox.publish(
        moves.stream()
            .map(
                one ->
                    new Message(
                        TOPIC,
                        "ClaimStateChanged",
                        one.claim(),
                        one.practice(),
                        new ClaimStateChanged(
                            one.claim(),
                            one.practice(),
                            one.encounter(),
                            one.from(),
                            one.to(),
                            at)))
            .toList());
  }

  @Override
  public void submitted(List<Try> tries, Instant at) {
    outbox.publish(
        tries.stream()
            .map(
                one ->
                    new Message(
                        TOPIC,
                        "ClaimSubmitted",
                        one.claim(),
                        one.practice(),
                        new ClaimSubmitted(
                            one.claim(),
                            one.practice(),
                            one.submission(),
                            one.batch(),
                            one.seq(),
                            one.pcn(),
                            one.frequency(),
                            at)))
            .toList());
  }

  @Override
  public void send(List<Batch> batches) {
    outbox.enqueue(
        batches.stream()
            .map(
                one ->
                    new Message(
                        "cb.edi.send-batch",
                        "SendBatch",
                        one.id(),
                        one.practice(),
                        new SendBatch(one.id(), one.practice(), one.payer())))
            .toList());
  }
}
