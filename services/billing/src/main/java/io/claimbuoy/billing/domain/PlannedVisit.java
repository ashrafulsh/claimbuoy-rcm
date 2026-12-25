package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PlannedVisit(
    UUID id,
    UUID patientId,
    String patientNumber,
    Patient.Name name,
    UUID coverageId,
    String payerName,
    LocalDate visitDate,
    int place,
    EligibilityCheck check) {

  public enum Source {
    PERSON,
    FILE
  }

  public record Row(Long line, String practice, String patient, LocalDate day) {}

  public record Loaded(int planned, List<BadRow> bad) {}
}
