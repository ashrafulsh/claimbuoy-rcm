package io.claimbuoy.billing.domain.claim;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

public enum ClaimState {
  DRAFT,
  SCRUB_FAILED,
  READY,
  QUEUED,
  SUBMITTED,
  ACCEPTED_BY_CLEARINGHOUSE,
  ACCEPTED_BY_PAYER,
  REJECTED,
  ADJUDICATED_PAID,
  ADJUDICATED_PARTIAL,
  ADJUDICATED_DENIED,
  CLOSED,
  VOIDED;

  private static final Set<ClaimState> ADJUDICATED =
      EnumSet.of(ADJUDICATED_PAID, ADJUDICATED_PARTIAL, ADJUDICATED_DENIED);

  public boolean canBecome(ClaimState next) {
    if (this == next || this == VOIDED) {
      return false;
    }
    if (next == VOIDED) {
      return true;
    }
    return switch (this) {
      case DRAFT -> next == SCRUB_FAILED || next == READY;
      case SCRUB_FAILED -> next == READY || next == ACCEPTED_BY_PAYER;
      case READY -> next == SCRUB_FAILED || next == QUEUED || next == ACCEPTED_BY_PAYER;
      case QUEUED -> true;
      case SUBMITTED ->
          next == QUEUED || next == ACCEPTED_BY_CLEARINGHOUSE || isAnswer(next, ACCEPTED_BY_PAYER);
      case ACCEPTED_BY_CLEARINGHOUSE -> isAnswer(next, ACCEPTED_BY_PAYER);
      case ACCEPTED_BY_PAYER -> isAnswer(next, REJECTED);
      case REJECTED ->
          next == SCRUB_FAILED
              || next == READY
              || next == ACCEPTED_BY_PAYER
              || ADJUDICATED.contains(next);
      default ->
          next == QUEUED
              || next == ACCEPTED_BY_PAYER
              || next == CLOSED
              || ADJUDICATED.contains(next);
    };
  }

  private static boolean isAnswer(ClaimState next, ClaimState also) {
    return next == also || next == REJECTED || next.isDecided();
  }

  public boolean isDecided() {
    return this == CLOSED || ADJUDICATED.contains(this);
  }

  public boolean isOut() {
    return this != VOIDED && ordinal() >= QUEUED.ordinal() && this != REJECTED;
  }

  public ClaimState afterFailedTry(ClaimState wanted) {
    return isDecided() ? this : wanted;
  }

  public Set<ClaimState> before() {
    return Arrays.stream(values())
        .filter(one -> one.canBecome(this))
        .collect(Collectors.toUnmodifiableSet());
  }
}
