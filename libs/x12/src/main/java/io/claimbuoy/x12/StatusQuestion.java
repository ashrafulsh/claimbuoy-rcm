package io.claimbuoy.x12;

import java.time.LocalDate;

public record StatusQuestion(
    String payerName,
    String payerId,
    String providerName,
    String npi,
    String trace,
    String patientControlNumber,
    String payerClaimNumber,
    String memberId,
    Claim.Person subscriber,
    Claim.Person patient,
    long chargeCents,
    LocalDate firstDay,
    LocalDate lastDay) {

  @Override
  public String toString() {
    return "StatusQuestion[trace=" + trace + "]";
  }
}
