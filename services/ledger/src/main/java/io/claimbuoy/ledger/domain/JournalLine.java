package io.claimbuoy.ledger.domain;

public record JournalLine(Account account, long cents, Dimensions about) {

  public JournalLine {
    if (cents == 0 || cents == Long.MIN_VALUE) {
      throw new IllegalArgumentException("A line moves nothing, or more than can be taken back.");
    }
    if (!account.isExplainedBy(about)) {
      throw new IllegalArgumentException("A line on " + account + " does not say whose it is.");
    }
  }

  JournalLine mirror() {
    return new JournalLine(account, -cents, about);
  }
}
