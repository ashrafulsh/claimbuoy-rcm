package io.claimbuoy.ledger.domain.posting;

import java.util.EnumSet;
import java.util.Set;

public enum WayOut {
  CHOOSE_CLAIM("CLAIM_CHOSEN"),
  CHOOSE_LINES("LINES_CHOSEN"),
  CHOOSE_ORIGINAL("ORIGINAL_CHOSEN"),
  RETRY("RETRIED"),
  ACCEPT_OVERPAYMENT("OVERPAYMENT_ACCEPTED"),
  POST_BY_HAND("POSTED_BY_HAND"),
  ACCEPT_TAKEBACK("TAKEBACK_ACCEPTED"),
  DISMISS("DISMISSED");

  private static final Set<Reason> OVERPAID =
      EnumSet.of(Reason.ALREADY_DECIDED, Reason.WOULD_OVERPAY);
  private static final Set<Reason> TAKEN_BACK =
      EnumSet.of(Reason.REVERSAL, Reason.REVERSAL_DIFFERS, Reason.REVERSAL_WITHOUT_ORIGINAL);
  private static final Set<Reason> NOTHING_TO_DECIDE =
      EnumSet.of(Reason.ALREADY_DECIDED, Reason.REVERSAL_WITHOUT_ORIGINAL, Reason.UNPOSTED);
  private static final Set<Reason> BY_HAND =
      EnumSet.of(
          Reason.HELD_BY_CHECK,
          Reason.CHARGE_DIFFERS,
          Reason.LINE_NOT_FOUND,
          Reason.ALREADY_DECIDED,
          Reason.WOULD_OVERPAY,
          Reason.REVERSAL_DIFFERS,
          Reason.UNPOSTED);

  private final String solution;

  WayOut(String solution) {
    this.solution = solution;
  }

  public String solution() {
    return solution;
  }

  public static Set<WayOut> of(
      Reason reason, long paidCents, boolean isReversal, boolean hasClaim) {
    if (reason == Reason.PROVIDER_LEVEL) {
      return Set.of();
    }
    Set<WayOut> ways = EnumSet.of(RETRY);
    if (reason == Reason.CLAIM_NOT_FOUND || (reason == Reason.UNPOSTED && !isReversal)) {
      ways.add(CHOOSE_CLAIM);
    }
    if (TAKEN_BACK.contains(reason) || (reason == Reason.UNPOSTED && isReversal)) {
      ways.add(CHOOSE_ORIGINAL);
    }
    if (isReversal
        && paidCents < 0
        && (reason == Reason.REVERSAL_WITHOUT_ORIGINAL || reason == Reason.HELD_BY_CHECK)) {
      ways.add(ACCEPT_TAKEBACK);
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
    if (paidCents == 0 && (!hasClaim || NOTHING_TO_DECIDE.contains(reason))) {
      ways.add(DISMISS);
    }
    return ways;
  }
}
