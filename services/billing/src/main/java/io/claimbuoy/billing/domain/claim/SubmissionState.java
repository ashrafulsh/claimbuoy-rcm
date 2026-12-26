package io.claimbuoy.billing.domain.claim;

public enum SubmissionState {
  QUEUED(5),
  SUBMITTED(10),
  OMITTED(0),
  ABANDONED(0),
  ACCEPTED(20),
  REJECTED(25),
  ACCEPTED_BY_PAYER(30);

  private final int rank;

  SubmissionState(int rank) {
    this.rank = rank;
  }

  public boolean isOut() {
    return rank > 0;
  }

  public boolean canBecome(SubmissionState next) {
    return this == QUEUED && !next.isOut() || isOut() && next.rank > rank;
  }

  public SubmissionState after(SubmissionState answer) {
    return isOut() && canBecome(answer) ? answer : this;
  }
}
