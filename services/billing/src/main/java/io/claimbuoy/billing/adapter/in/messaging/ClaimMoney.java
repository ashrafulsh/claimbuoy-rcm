package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.ClaimPaymentStore.DecidedLine;
import io.claimbuoy.billing.application.ClaimPaymentStore.Decision;
import io.claimbuoy.billing.application.ClaimPayments;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.messaging.MessageRefused;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
class ClaimMoney implements EventReader {

  private record Posted(
      UUID claimId,
      String payerClaimNumber,
      LocalDate paymentDate,
      Long openCents,
      List<DecidedLine> lines) {}

  private final ClaimPayments payments;

  ClaimMoney(ClaimPayments payments) {
    this.payments = payments;
  }

  @Override
  public String name() {
    return "claim-money";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.ledger.money.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<Decision> decisions =
        events.stream()
            .filter(event -> event.eventType().equals("ClaimPosted"))
            .map(ClaimMoney::decision)
            .toList();
    if (!decisions.isEmpty()) {
      payments.decided(decisions);
    }
  }

  private static Decision decision(Event event) {
    Posted told = event.payload(Posted.class);
    if (told.claimId() == null
        || told.paymentDate() == null
        || told.openCents() == null
        || told.lines() == null) {
      throw new MessageRefused("The event names no claim or no decision.");
    }
    return new Decision(
        told.claimId(),
        told.payerClaimNumber(),
        told.paymentDate(),
        told.openCents(),
        told.lines().stream()
            .collect(Collectors.toMap(DecidedLine::claimLineId, Function.identity())));
  }
}
