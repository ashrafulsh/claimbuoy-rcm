package io.claimbuoy.billing.domain.claim;

public enum SubmissionState {
  QUEUED,
  SUBMITTED,
  OMITTED,
  ABANDONED,
  ACCEPTED,
  REJECTED;

  public boolean canBecome(SubmissionState next) {
    return switch (this) {
      case QUEUED -> next == SUBMITTED || next == OMITTED || next == ABANDONED;
      case SUBMITTED -> next == ACCEPTED || next == REJECTED;
      default -> false;
    };
  }
}
