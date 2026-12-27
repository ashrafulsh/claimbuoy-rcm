package io.claimbuoy.ledger.domain.posting;

public enum Role {
  CONTRACTUAL,
  PATIENT_DEDUCTIBLE,
  PATIENT_COINSURANCE,
  PATIENT_COPAY,
  PATIENT_NONCOVERED,
  DENIAL,
  PRIOR_PAYER,
  SEQUESTRATION,
  UNMAPPED;

  enum Part {
    CONTRACT,
    GOVERNMENT,
    PATIENT,
    DENIED,
    NOT_POSTED
  }

  Part part() {
    return switch (this) {
      case CONTRACTUAL -> Part.CONTRACT;
      case SEQUESTRATION -> Part.GOVERNMENT;
      case PATIENT_DEDUCTIBLE, PATIENT_COINSURANCE, PATIENT_COPAY, PATIENT_NONCOVERED ->
          Part.PATIENT;
      case DENIAL -> Part.DENIED;
      case PRIOR_PAYER, UNMAPPED -> Part.NOT_POSTED;
    };
  }
}
