package io.claimbuoy.edi.domain;

public record RemitIssue(Level level, Integer line, Code code, Long expected, Long found) {

  public enum Level {
    LINE,
    CLAIM,
    REMITTANCE
  }

  public enum Code {
    LINE_UNBALANCED,
    CLAIM_UNBALANCED,
    CHARGE_DIFFERS,
    TOO_MANY_LINES,
    TOO_MANY_ADJUSTMENTS,
    REVERSAL_PR_OMITTED,
    TOTAL_UNBALANCED,
    NEGATIVE_PAYMENT,
    TOO_MANY_PROVIDER_ENTRIES,
    PAYEE_UNKNOWN,
    PAYER_UNKNOWN
  }

  public boolean holds() {
    return code != Code.CHARGE_DIFFERS && code != Code.REVERSAL_PR_OMITTED;
  }
}
