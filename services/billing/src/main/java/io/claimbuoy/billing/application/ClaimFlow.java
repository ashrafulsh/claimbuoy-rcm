package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimStore.Added;
import io.claimbuoy.billing.application.ClaimStore.Head;
import io.claimbuoy.billing.application.ClaimStore.NewClaim;
import io.claimbuoy.billing.application.ClaimStore.Step;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Deadline;
import io.claimbuoy.billing.domain.pricing.PricedLine;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;

@NotAudited(because = "whoever changes or checks the visit records that")
public class ClaimFlow {

  private static final Set<ClaimState> CHECKED =
      EnumSet.of(ClaimState.DRAFT, ClaimState.SCRUB_FAILED, ClaimState.READY, ClaimState.REJECTED);

  private final ClaimStore store;
  private final PayerStore payers;
  private final Prices prices;
  private final ClaimEvents events;
  private final Clock clock;

  public ClaimFlow(
      ClaimStore store, PayerStore payers, Prices prices, ClaimEvents events, Clock clock) {
    this.store = store;
    this.payers = payers;
    this.prices = prices;
    this.events = events;
    this.clock = clock;
  }

  void build(Encounter visit, Coverage coverage) {
    LocalDate day = visit.charges().serviceDate();
    UUID payer = coverage.terms().payerId();
    List<PricedLine> priced =
        prices
            .quote(
                visit.practiceId(),
                payer,
                day,
                visit.charges().lines().stream()
                    .map(
                        line ->
                            new Prices.WantedLine(
                                line.code(),
                                line.modifiers(),
                                visit.charges().place(),
                                line.units(),
                                line.chargeCents()))
                    .toList())
            .lines();
    NewClaim claim =
        new NewClaim(
            visit, coverage.id(), payer, expected(priced), priced, filing(payer, day).orElse(null));
    Added added = store.add(claim, clock.instant());
    events.created(added, claim);
  }

  private static Long expected(List<PricedLine> priced) {
    return priced.stream().map(PricedLine::expectedCents).anyMatch(Objects::isNull)
        ? null
        : priced.stream().mapToLong(PricedLine::expectedCents).reduce(0, Math::addExact);
  }

  private Optional<Deadline> filing(UUID payer, LocalDate day) {
    return payers.rules(payer).stream()
        .filter(rule -> rule.effective().contains(day))
        .findFirst()
        .map(PayerRule::terms)
        .map(terms -> Deadline.filing(day, terms.filingUnit(), terms.filingValue()));
  }

  void checked(UUID encounter, boolean hasErrors, boolean isFirstPass) {
    Head claim = store.ofEncounter(encounter).orElse(null);
    if (claim == null) {
      return;
    }
    if (!claim.isTimed() && claim.state() != ClaimState.VOIDED) {
      filing(claim.payer(), claim.serviceDate())
          .ifPresent(deadline -> store.add(claim.id(), deadline));
    }
    if (claim.state() == ClaimState.DRAFT) {
      store.checked(claim.id(), isFirstPass);
    }
    ClaimState to = hasErrors ? ClaimState.SCRUB_FAILED : ClaimState.READY;
    Instant now = clock.instant();
    events.moved(
        store.move(
            List.of(Step.to(claim.id(), to, "CHECKED")),
            to.before().stream().filter(CHECKED::contains).collect(Collectors.toSet()),
            now),
        now);
  }

  void requireMayTakeBack(UUID encounter) {
    if (store.ofEncounter(encounter).filter(claim -> claim.state().isOut()).isPresent()) {
      throw out();
    }
  }

  void withdraw(UUID encounter) {
    Head claim = store.ofEncounter(encounter).orElse(null);
    if (claim == null || claim.state() == ClaimState.VOIDED) {
      return;
    }
    Instant now = clock.instant();
    var moved =
        store.move(
            List.of(Step.to(claim.id(), ClaimState.VOIDED, "VISIT_TAKEN_BACK")), CHECKED, now);
    if (moved.isEmpty()) {
      throw out();
    }
    store.cancelDeadlines(claim.id());
    events.moved(moved, now);
  }

  private static RuntimeException out() {
    return Problems.refusal(
        HttpStatus.CONFLICT,
        "claim-out",
        "The claim of this visit is on its way or was sent. Void the claim first.");
  }
}
