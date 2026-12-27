package io.claimbuoy.ledger.domain.posting;

import java.util.EnumSet;
import java.util.Set;

public enum WayOut {
  CHOOSE_CLAIM("CLAIM_CHOSEN"),
  CHOOSE_LINES("LINES_CHOSEN"),
  RETRY("RETRIED"),
  ACCEPT_OVERPAYMENT("OVERPAYMENT_ACCEPTED"),
  POST_BY_HAND("POSTED_BY_HAND"),
  DISMISS("DISMISSED");

  private static final Set<Reason> OVERPAID =
      EnumSet.of(Reason.ALREADY_DECIDED, Reason.WOULD_OVERPAY);
  private static final Set<Reason> BY_HAND =
      EnumSet.of(
          Reason.HELD_BY_CHECK,
          Reason.CHARGE_DIFFERS,
          Reason.LINE_NOT_FOUND,
          Reason.ALREADY_DECIDED,
          Reason.WOULD_OVERPAY);

  private final String solution;

  WayOut(String solution) {
    this.solution = solution;
  }

  public String solution() {
    return solution;
  }

  public static Set<WayOut> of(Reason reason, long paidCents, boolean hasClaim) {
    if (reason == Reason.PROVIDER_LEVEL) {
      return Set.of();
    }
    Set<WayOut> ways = EnumSet.of(RETRY);
    if (reason == Reason.CLAIM_NOT_FOUND) {
      ways.add(CHOOSE_CLAIM);
    }
    if (reason == Reason.LINE_NOT_FOUND && hasClaim) {
      ways.add(CHOOSE_LINES);
    }
    if (OVERPAID.contains(reason) && hasClaim && paidCents > 0) {
      ways.add(ACCEPT_OVERPAYMENT);
    }
    if (BY_HAND.contains(reason) && hasClaim) {
      ways.add(POST_BY_HAND);
    }
    if (paidCents == 0 && (!hasClaim || reason == Reason.ALREADY_DECIDED)) {
      ways.add(DISMISS);
    }
    return ways;
  }
}
