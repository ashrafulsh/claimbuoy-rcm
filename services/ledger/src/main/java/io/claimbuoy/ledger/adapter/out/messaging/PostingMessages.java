package io.claimbuoy.ledger.adapter.out.messaging;

import io.claimbuoy.ledger.application.PostingEvents;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class PostingMessages implements PostingEvents {

  private static final String QUEUE = "cb.ledger.post-remittance";
  private static final String TOPIC = "cb.ledger.money.v1";

  private record PostRemittance(UUID remittanceId) {}

  private record Line(
      UUID claimLineId,
      UUID chargeLineId,
      long paidCents,
      long allowedCents,
      long contractCents,
      long governmentCents,
      long patientCents,
      long deniedCents,
      List<String> deniedCodes,
      List<Adjustment> adjustments) {

    static Line of(Decided one) {
      return new Line(
          one.line().id(),
          one.line().chargeLine(),
          one.paidCents(),
          Math.addExact(one.paidCents(), one.patientCents()),
          one.contractCents(),
          one.governmentCents(),
          one.patientCents(),
          one.deniedCents(),
          one.deniedCodes(),
          one.adjustments());
    }
  }

  private record ClaimPosted(
      UUID postingId,
      UUID claimId,
      UUID practiceId,
      UUID payerId,
      UUID remittanceId,
      String status,
      Kind kind,
      Boolean restored,
      Boolean undecides,
      String payerClaimNumber,
      LocalDate paymentDate,
      long openCents,
      List<Adjustment> adjustments,
      List<Line> lines) {}

  private record ClaimUnposted(
      UUID postingId,
      UUID claimId,
      UUID practiceId,
      UUID payerId,
      UUID remittanceId,
      boolean undecides,
      long openCents,
      List<UUID> claimLineIds) {}

  private final Outbox outbox;

  PostingMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void ready(Collection<UUID> remittances) {
    outbox.enqueue(
        remittances.stream()
            .map(id -> new Message(QUEUE, "PostRemittance", id, null, new PostRemittance(id)))
            .toList());
  }

  @Override
  public void posted(Payment payment, List<Decision> decisions) {
    outbox.publish(decisions.stream().map(one -> message(payment, one)).toList());
  }

  @Override
  public void restored(List<Restored> decisions) {
    outbox.publish(decisions.stream().map(one -> message(one.payment(), one.decision())).toList());
  }

  @Override
  public void unposted(List<Unposted> postings) {
    outbox.publish(
        postings.stream()
            .map(
                one ->
                    new Message(
                        TOPIC,
                        "ClaimUnposted",
                        one.claim(),
                        one.payment().practice(),
                        new ClaimUnposted(
                            one.posting(),
                            one.claim(),
                            one.payment().practice(),
                            one.payment().payer(),
                            one.payment().id(),
                            one.isUndeciding(),
                            one.openCents(),
                            one.claimLines())))
            .toList());
  }

  private static Message message(Payment payment, Decision one) {
    return new Message(
        TOPIC,
        "ClaimPosted",
        one.claim().id(),
        payment.practice(),
        new ClaimPosted(
            one.posting(),
            one.claim().id(),
            payment.practice(),
            payment.payer(),
            payment.id(),
            one.paid().status(),
            one.kind() == Kind.RESTORED ? Kind.DECISION : one.kind(),
            one.kind() == Kind.RESTORED ? true : null,
            one.kind() == Kind.REVERSAL ? one.isUndeciding() : null,
            one.paid().payerClaimNumber(),
            payment.day(),
            one.openCents(),
            one.paid().adjustments(),
            one.lines().stream().map(Line::of).toList()));
  }
}
