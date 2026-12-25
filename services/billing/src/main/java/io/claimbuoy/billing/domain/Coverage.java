package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.UUID;

public record Coverage(
    UUID id, UUID practiceId, UUID patientId, Terms terms, Patient.Status status, int version) {

  public enum Relationship {
    SELF,
    SPOUSE,
    CHILD,
    OTHER
  }

  public record Subscriber(Patient.Name name, LocalDate birthDate, Patient.Sex sex) {}

  public record Terms(
      UUID payerId,
      int order,
      Relationship relationship,
      String memberId,
      Subscriber subscriber,
      Days effective) {}

  public boolean covers(LocalDate day) {
    return status == Patient.Status.ACTIVE && terms.effective().contains(day);
  }
}
