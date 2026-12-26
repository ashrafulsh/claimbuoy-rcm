package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ClaimContent(
    Biller biller,
    Payment coverage,
    Person subscriber,
    Person patient,
    String placeOfService,
    String authorization,
    List<String> diagnoses,
    Rendering rendering,
    long totalCents,
    List<Line> lines) {

  public record Biller(String name, String npi, String taxId, Patient.Address address) {}

  public record Payment(
      int order,
      Coverage.Relationship relationship,
      String memberId,
      String filingIndicator,
      String payerId,
      String payerName) {}

  public record Person(
      Patient.Name name, LocalDate birthDate, Patient.Sex sex, Patient.Address address) {}

  public record Rendering(String lastName, String firstName, String npi, String taxonomy) {}

  public record Line(
      UUID id,
      LocalDate serviceDate,
      String code,
      List<String> modifiers,
      int units,
      long chargeCents,
      List<Integer> pointers) {

    public Line {
      modifiers = List.copyOf(modifiers);
      pointers = List.copyOf(pointers);
    }
  }

  public ClaimContent {
    diagnoses = List.copyOf(diagnoses);
    lines = List.copyOf(lines);
  }

  @Override
  public String toString() {
    return "ClaimContent[lines=" + lines.size() + "]";
  }
}
