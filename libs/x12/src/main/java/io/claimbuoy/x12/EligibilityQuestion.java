package io.claimbuoy.x12;

import java.time.LocalDate;

public record EligibilityQuestion(
    String payerName,
    String payerId,
    String providerName,
    String npi,
    String trace,
    String memberId,
    Claim.Person subscriber,
    Claim.Person patient,
    String serviceType,
    LocalDate onDate) {

  @Override
  public String toString() {
    return "EligibilityQuestion[trace=" + trace + "]";
  }
}
