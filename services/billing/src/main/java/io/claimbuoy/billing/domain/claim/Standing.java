package io.claimbuoy.billing.domain.claim;

import java.util.EnumSet;
import java.util.Set;

public record Standing(
    SubmissionState submission,
    ClaimState claim,
    ClaimState before,
    boolean isRejected,
    boolean isLast,
    boolean hasLaterOut) {

  public enum Doubt {
    NONE,
    ARRIVED_LATE,
    ANSWER_CONFLICT,
    TWO_LIVE_CLAIMS
  }

  private static final Set<ClaimState> WAITING =
      EnumSet.of(ClaimState.QUEUED, ClaimState.SUBMITTED, ClaimState.ACCEPTED_BY_CLEARINGHOUSE);

  public Standing after(SubmissionState answer) {
    SubmissionState next = submission.after(answer);
    if (next == submission) {
      return this;
    }
    ClaimState wanted = claimAfter(next);
    boolean isFollowed =
        speaksForTheClaim(next) && isOpen() && (claim == wanted || claim.canBecome(wanted));
    return isFollowed
        ? new Standing(next, wanted, before, next == SubmissionState.REJECTED, isLast, hasLaterOut)
        : new Standing(next, claim, before, isRejected, isLast, hasLaterOut);
  }

  private boolean speaksForTheClaim(SubmissionState next) {
    return isLast || next == SubmissionState.ACCEPTED_BY_PAYER && !hasLaterOut;
  }

  private boolean isOpen() {
    return WAITING.contains(claim) || isRejected && (!claim.isDecided() || before.isDecided());
  }

  private ClaimState claimAfter(SubmissionState answered) {
    return switch (answered) {
      case ACCEPTED -> ClaimState.ACCEPTED_BY_CLEARINGHOUSE;
      case ACCEPTED_BY_PAYER -> ClaimState.ACCEPTED_BY_PAYER;
      case REJECTED -> before.afterFailedTry(ClaimState.REJECTED);
      default -> ClaimState.SUBMITTED;
    };
  }

  public Doubt doubtAbout(SubmissionState answer) {
    boolean isAcceptedByPayer = answer == SubmissionState.ACCEPTED_BY_PAYER;
    if (submission == SubmissionState.ABANDONED
        && (isAcceptedByPayer || answer == SubmissionState.ACCEPTED)) {
      return Doubt.ARRIVED_LATE;
    }
    if (submission == SubmissionState.ACCEPTED_BY_PAYER && answer == SubmissionState.REJECTED) {
      return Doubt.ANSWER_CONFLICT;
    }
    return submission == SubmissionState.REJECTED && isAcceptedByPayer && hasLaterOut
        ? Doubt.TWO_LIVE_CLAIMS
        : Doubt.NONE;
  }
}
