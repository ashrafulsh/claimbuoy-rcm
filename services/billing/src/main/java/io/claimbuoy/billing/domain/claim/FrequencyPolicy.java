package io.claimbuoy.billing.domain.claim;

import io.claimbuoy.billing.domain.PayerRule.CorrectedClaimPolicy;

public final class FrequencyPolicy {

  public enum Wanted {
    SEND,
    CORRECT,
    VOID
  }

  public enum Last {
    NONE,
    FAILED,
    OPEN,
    DECIDED,
    VOIDED;

    public static Last of(ClaimState state) {
      return switch (state) {
        case DRAFT, SCRUB_FAILED, READY -> NONE;
        case REJECTED -> FAILED;
        case VOIDED -> VOIDED;
        default -> state.isDecided() ? DECIDED : OPEN;
      };
    }
  }

  public enum Answer {
    NEW("1"),
    REPLACE("7"),
    VOID("8"),
    APPEAL_INSTEAD(null),
    VOID_NOT_ACCEPTED(null),
    PAYER_NUMBER_MISSING(null),
    ANSWER_OPEN(null),
    NOT_DECIDED(null),
    DECIDED_ALREADY(null),
    VOIDED_ALREADY(null);

    private final String code;

    Answer(String code) {
      this.code = code;
    }

    public String code() {
      return code;
    }
  }

  private FrequencyPolicy() {}

  public static Answer of(
      Last last,
      CorrectedClaimPolicy policy,
      Wanted wanted,
      boolean hasPayerNumber,
      boolean isAskedForNew) {
    if (last == Last.OPEN) {
      return Answer.ANSWER_OPEN;
    }
    if (last == Last.VOIDED) {
      return Answer.VOIDED_ALREADY;
    }
    if (last != Last.DECIDED) {
      return wanted == Wanted.SEND ? Answer.NEW : Answer.NOT_DECIDED;
    }
    if (wanted == Wanted.SEND) {
      return Answer.DECIDED_ALREADY;
    }
    if (policy == CorrectedClaimPolicy.NEW_CLAIM_ONLY) {
      if (wanted == Wanted.VOID) {
        return Answer.VOID_NOT_ACCEPTED;
      }
      return isAskedForNew ? Answer.NEW : Answer.APPEAL_INSTEAD;
    }
    if (!hasPayerNumber) {
      return Answer.PAYER_NUMBER_MISSING;
    }
    return wanted == Wanted.VOID ? Answer.VOID : Answer.REPLACE;
  }
}
