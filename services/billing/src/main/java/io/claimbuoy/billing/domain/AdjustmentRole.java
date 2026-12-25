package io.claimbuoy.billing.domain;

import java.util.Collection;
import java.util.Comparator;
import java.util.UUID;

public enum AdjustmentRole {
  CONTRACTUAL,
  PATIENT_DEDUCTIBLE,
  PATIENT_COINSURANCE,
  PATIENT_COPAY,
  PATIENT_NONCOVERED,
  DENIAL,
  PRIOR_PAYER,
  SEQUESTRATION,
  UNMAPPED;

  public record Mapping(
      UUID id,
      UUID payerId,
      String payerName,
      AdjustmentGroup group,
      String reasonCode,
      AdjustmentRole role,
      int version) {

    private boolean fits(UUID payer, AdjustmentGroup wantedGroup, String reason) {
      return group == wantedGroup
          && reasonCode.equals(reason)
          && (payerId == null || payerId.equals(payer));
    }
  }

  public static AdjustmentRole of(
      Collection<Mapping> mappings, UUID payer, AdjustmentGroup group, String reason) {
    return mappings.stream()
        .filter(mapping -> mapping.fits(payer, group, reason))
        .max(Comparator.comparing(mapping -> mapping.payerId() != null))
        .map(Mapping::role)
        .orElse(UNMAPPED);
  }
}
