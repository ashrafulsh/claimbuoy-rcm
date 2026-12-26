package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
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
      Days effective) {

    public boolean isSameButDays(Terms other) {
      return equals(
          new Terms(
              other.payerId,
              other.order,
              other.relationship,
              other.memberId,
              other.subscriber,
              effective));
    }
  }

  public boolean covers(LocalDate day) {
    return status == Patient.Status.ACTIVE && terms.effective().contains(day);
  }

  public static List<Coverage> on(LocalDate day, List<Coverage> all) {
    return all.stream()
        .filter(one -> one.covers(day))
        .sorted(Comparator.comparingInt(one -> one.terms().order()))
        .toList();
  }

  public Subscriber holder(Patient patient) {
    return terms.subscriber() == null ? person(patient) : terms.subscriber();
  }

  public Subscriber dependent(Patient patient) {
    return terms.subscriber() == null ? null : person(patient);
  }

  private static Subscriber person(Patient patient) {
    Patient.Details details = patient.details();
    return new Subscriber(details.name(), details.birthDate(), details.sex());
  }
}
