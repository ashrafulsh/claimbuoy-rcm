package io.claimbuoy.x12;

import java.time.LocalDate;
import java.util.List;

public record Claim(
    Provider provider,
    Coverage coverage,
    Person subscriber,
    Dependent patient,
    String patientControlNumber,
    long totalCents,
    String placeOfService,
    Frequency frequency,
    String payerClaimNumber,
    String priorAuthorization,
    List<String> diagnoses,
    Rendering rendering,
    List<Line> lines) {

  public enum Frequency {
    ORIGINAL("1"),
    REPLACEMENT("7"),
    VOID("8");

    private final String code;

    Frequency(String code) {
      this.code = code;
    }

    String code() {
      return code;
    }

    static Frequency of(String code) {
      for (Frequency frequency : values()) {
        if (frequency.code.equals(code)) {
          return frequency;
        }
      }
      throw new IllegalArgumentException("frequency");
    }
  }

  public Claim {
    diagnoses = List.copyOf(diagnoses);
    lines = List.copyOf(lines);
  }

  @Override
  public String toString() {
    return "Claim[lines=" + lines.size() + "]";
  }

  public record Address(String line1, String line2, String city, String state, String zip) {
    @Override
    public String toString() {
      return "Address[]";
    }
  }

  public record Provider(String name, String npi, String taxId, String taxonomy, Address address) {
    @Override
    public String toString() {
      return "Provider[npi=" + npi + "]";
    }
  }

  public record Coverage(
      String order,
      String groupNumber,
      String filingCode,
      String memberId,
      String payerName,
      String payerId) {
    @Override
    public String toString() {
      return "Coverage[order=" + order + "]";
    }
  }

  public record Person(
      String lastName,
      String firstName,
      String middleName,
      LocalDate birthDate,
      String sex,
      Address address) {
    @Override
    public String toString() {
      return "Person[]";
    }
  }

  public record Dependent(Person person, String relationship) {}

  public record Rendering(String lastName, String firstName, String npi, String taxonomy) {}

  public record Line(
      String lineId,
      LocalDate serviceDate,
      String code,
      List<String> modifiers,
      long chargeCents,
      int units,
      List<Integer> diagnosisPointers) {
    public Line {
      modifiers = List.copyOf(modifiers);
      diagnosisPointers = List.copyOf(diagnosisPointers);
    }

    @Override
    public String toString() {
      return "Line[]";
    }
  }
}
