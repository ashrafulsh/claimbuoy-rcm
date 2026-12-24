package io.claimbuoy.x12;

public record BalanceIssue(Level level, String reference, long expected, long found) {
  public enum Level {
    LINE,
    CLAIM,
    CHARGE,
    TRANSACTION
  }
}
