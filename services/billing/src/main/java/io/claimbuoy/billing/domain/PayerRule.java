package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PayerRule(UUID id, Days effective, Terms terms) {

  public enum FilingUnit {
    DAY,
    YEAR;

    public LocalDate last(LocalDate from, int value) {
      return this == DAY ? from.plusDays(value) : from.plusYears(value);
    }
  }

  public enum SecondaryFilingBasis {
    PRIMARY_REMIT_DATE,
    SERVICE_DATE
  }

  public enum CorrectedClaimPolicy {
    FREQ_7_8,
    NEW_CLAIM_ONLY
  }

  public enum PriorAuthRoute {
    FHIR,
    X12_278,
    NONE
  }

  public enum AppealBasis {
    SENT,
    RECEIVED
  }

  public record AppealLevel(int days, AppealBasis basis) {}

  public record Authorizations(
      PriorAuthRoute route, List<String> requiredFor, Integer urgentHours, Integer standardDays) {

    public Authorizations {
      requiredFor = List.copyOf(requiredFor);
    }
  }

  public record Patience(int fileAnswerHours, int claimAnswerDays, int decisionDays) {

    public static final Patience USUAL = new Patience(24, 3, 21);
  }

  public record Terms(
      FilingUnit filingUnit,
      int filingValue,
      SecondaryFilingBasis secondaryFilingBasis,
      CorrectedClaimPolicy correctedClaimPolicy,
      int correctedFilingDays,
      Authorizations authorizations,
      List<AppealLevel> appealLevels,
      int noticePresumedDays,
      Integer overpaymentDays,
      boolean omitsPatientShareInReversal,
      Patience patience) {

    public Terms {
      appealLevels = List.copyOf(appealLevels);
    }
  }
}
