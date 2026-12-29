package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.ClaimPaymentStore.DecidedLine;
import io.claimbuoy.billing.application.ClaimPaymentStore.Decision;
import io.claimbuoy.billing.application.ClaimPaymentStore.Said;
import io.claimbuoy.billing.application.ClaimPayments;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.messaging.MessageRefused;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
class ClaimMoney implements EventReader {

  private static final String REVERSAL = "REVERSAL";

  private record Posted(
      UUID claimId,
      String kind,
      Boolean undecides,
      String payerClaimNumber,
      LocalDate paymentDate,
      Long openCents,
      List<DecidedLine> lines) {}

  private record Unposted(
      UUID claimId, Boolean undecides, Long openCents, List<UUID> claimLineIds) {}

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
            .flatMap(
                event ->
                    switch (event.eventType()) {
                      case "ClaimPosted" -> Stream.of(decision(event));
                      case "ClaimUnposted" -> Stream.of(unposted(event));
                      default -> Stream.<Decision>empty();
                    })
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
        || told.lines() == null
        || told.lines().stream().anyMatch(ClaimMoney::hasNoFigures)
        || (REVERSAL.equals(told.kind()) && told.undecides() == null)) {
      throw new MessageRefused("The event names no claim or no decision.");
    }
    boolean takesBack = REVERSAL.equals(told.kind());
    boolean keepsTheDecision = takesBack && !told.undecides();
    return new Decision(
        told.claimId(),
        told.payerClaimNumber(),
        keepsTheDecision ? null : told.paymentDate(),
        told.openCents(),
        keepsTheDecision
            ? Map.of()
            : told.lines().stream()
                .map(line -> takesBack ? line.undecided() : line)
                .collect(Collectors.toMap(DecidedLine::claimLineId, Function.identity())),
        keepsTheDecision ? Said.LEAVES : Said.DECIDES);
  }

  private static Decision unposted(Event event) {
    Unposted told = event.payload(Unposted.class);
    if (told.claimId() == null
        || told.undecides() == null
        || told.openCents() == null
        || told.claimLineIds() == null) {
      throw new MessageRefused("The event names no claim that was unposted.");
    }
    return new Decision(
        told.claimId(),
        null,
        null,
        told.openCents(),
        told.claimLineIds().stream()
            .map(line -> new DecidedLine(line, null, null, null, null, null))
            .collect(Collectors.toMap(DecidedLine::claimLineId, Function.identity())),
        told.undecides() ? Said.TAKES_AWAY : Said.LEAVES);
  }

  private static boolean hasNoFigures(DecidedLine line) {
    return line.paidCents() == null
        || line.allowedCents() == null
        || line.patientCents() == null
        || line.deniedCents() == null
        || line.deniedCodes() == null;
  }
}
