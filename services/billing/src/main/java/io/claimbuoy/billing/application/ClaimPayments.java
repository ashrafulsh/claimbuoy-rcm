package io.claimbuoy.billing.application;

import io.claimbuoy.billing.application.ClaimPaymentStore.DecidedLine;
import io.claimbuoy.billing.application.ClaimPaymentStore.Decision;
import io.claimbuoy.billing.application.ClaimPaymentStore.Said;
import io.claimbuoy.billing.application.ClaimStore.Step;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.PaidLines;
import io.claimbuoy.platform.audit.NotAudited;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;

@NotAudited(because = "it repeats what the journal says")
public class ClaimPayments {

  private static final Set<ClaimState> BACK_ON_THE_DESK =
      EnumSet.of(ClaimState.SCRUB_FAILED, ClaimState.READY);

  private static final Set<ClaimState> DECIDED =
      Arrays.stream(ClaimState.values())
          .filter(ClaimState::isDecided)
          .collect(Collectors.toUnmodifiableSet());

  private record Way(ClaimState to, Set<ClaimState> from) {}

  private final ClaimPaymentStore store;
  private final ClaimStore claims;
  private final ClaimEvents events;
  private final Clock clock;

  public ClaimPayments(
      ClaimPaymentStore store, ClaimStore claims, ClaimEvents events, Clock clock) {
    this.store = store;
    this.claims = claims;
    this.events = events;
    this.clock = clock;
  }

  @Transactional
  public void decided(List<Decision> all) {
    Map<UUID, Decision> newest = new LinkedHashMap<>();
    all.forEach(one -> newest.merge(one.claim(), one, ClaimPayments::together));
    Set<UUID> told =
        all.stream()
            .filter(one -> one.said() == Said.DECIDES)
            .map(Decision::claim)
            .collect(Collectors.toSet());
    store.keep(newest.values());
    Map<Way, List<UUID>> wanted = new HashMap<>();
    List<UUID> back = new ArrayList<>();
    store
        .linesOf(newest.keySet())
        .forEach(
            (claim, lines) -> {
              Decision decision = newest.get(claim);
              if (decision.said() == Said.TAKES_AWAY && PaidLines.isUndecided(lines)) {
                back.add(claim);
              } else {
                ClaimState state = PaidLines.stateOf(lines);
                Set<ClaimState> from =
                    told.contains(claim) ? state.before() : from(state, decision);
                wanted.computeIfAbsent(new Way(state, from), way -> new ArrayList<>()).add(claim);
              }
            });
    Instant now = clock.instant();
    if (!back.isEmpty()) {
      store.undecided(back);
      move(back, ClaimState.ACCEPTED_BY_PAYER, DECIDED, "UNPOSTED", now);
    }
    move(told, ClaimState.ACCEPTED_BY_PAYER, BACK_ON_THE_DESK, "PAYER_HAS_IT", now);
    wanted.forEach((way, some) -> move(some, way.to(), way.from(), "DECIDED", now));
    move(
        newest.values().stream().filter(Decision::endsTheClaim).map(Decision::claim).toList(),
        ClaimState.CLOSED,
        DECIDED,
        "NOTHING_OPEN",
        now);
  }

  private static Set<ClaimState> from(ClaimState state, Decision decision) {
    if (decision.said() == Said.LEAVES) {
      return decision.openCents() == 0 ? Set.of() : EnumSet.of(ClaimState.CLOSED);
    }
    return DECIDED.stream().filter(one -> one != state).collect(Collectors.toUnmodifiableSet());
  }

  private void move(
      Collection<UUID> some, ClaimState to, Set<ClaimState> from, String kind, Instant now) {
    if (!some.isEmpty() && !from.isEmpty()) {
      events.moved(
          claims.move(some.stream().map(claim -> Step.to(claim, to, kind)).toList(), from, now),
          now);
    }
  }

  private static Decision together(Decision first, Decision later) {
    Map<UUID, DecidedLine> lines = new HashMap<>(first.lines());
    lines.putAll(later.lines());
    return new Decision(
        first.claim(),
        later.payerNumber() == null ? first.payerNumber() : later.payerNumber(),
        later.paidOn() == null ? first.paidOn() : later.paidOn(),
        later.openCents(),
        lines,
        later.said() == Said.LEAVES ? first.said() : later.said());
  }
}
