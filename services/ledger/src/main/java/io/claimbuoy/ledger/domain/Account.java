package io.claimbuoy.ledger.domain;

import java.util.Arrays;

public enum Account {
  BANK(1010),
  ERA_CLEARING(1020),
  AR_INSURANCE(1100),
  AR_PATIENT(1200),
  UNAPPLIED_INSURANCE(2100),
  PATIENT_UNAPPLIED(2200),
  PAYER_RECOVERY(2300),
  PAYER_CARRY_FORWARD(2310),
  REFUNDS_PAYABLE(2400),
  CHARGES(4000),
  CONTRACTUAL(4100),
  GOVERNMENT_REDUCTION(4110),
  WRITE_OFF(4200),
  BAD_DEBT(4210),
  INTEREST(4300),
  PROVIDER_LEVEL(5100);

  private final int code;

  Account(int code) {
    this.code = code;
  }

  public int code() {
    return code;
  }

  public static Account of(int code) {
    return Arrays.stream(values())
        .filter(account -> account.code == code)
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("There is no account " + code + "."));
  }

  boolean isExplainedBy(Dimensions about) {
    return switch (this) {
      case AR_INSURANCE ->
          about.chargeLine() != null && about.payer() != null && about.serviceDate() != null;
      case AR_PATIENT ->
          about.chargeLine() != null
              && about.patientAccount() != null
              && about.serviceDate() != null;
      case PATIENT_UNAPPLIED -> about.patientAccount() != null;
      case UNAPPLIED_INSURANCE, PAYER_RECOVERY, PAYER_CARRY_FORWARD -> about.payer() != null;
      default -> true;
    };
  }
}
