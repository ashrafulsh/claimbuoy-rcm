package io.claimbuoy.ledger.domain;

public enum ProviderLevel {
  RECOVERY(Account.PAYER_RECOVERY),
  CARRY_FORWARD(Account.PAYER_CARRY_FORWARD),
  INTEREST(Account.INTEREST),
  OTHER(Account.PROVIDER_LEVEL);

  private final Account account;

  ProviderLevel(Account account) {
    this.account = account;
  }

  public Account account() {
    return account;
  }

  public static ProviderLevel of(String reason) {
    return switch (reason) {
      case "WO", "72" -> RECOVERY;
      case "FB" -> CARRY_FORWARD;
      case "L6" -> INTEREST;
      default -> OTHER;
    };
  }
}
