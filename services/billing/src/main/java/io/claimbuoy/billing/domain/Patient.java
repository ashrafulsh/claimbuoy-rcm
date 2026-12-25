package io.claimbuoy.billing.domain;

import java.time.LocalDate;
import java.util.UUID;

public record Patient(
    UUID id,
    UUID practiceId,
    String practiceCode,
    String number,
    Details details,
    Estimate estimate,
    Status status,
    String registeredBecause,
    int version) {

  public enum Status {
    ACTIVE,
    INACTIVE
  }

  public enum Sex {
    F,
    M,
    U
  }

  public record Name(String first, String last) {

    public String initials() {
      return initial(first) + " " + initial(last);
    }

    private static String initial(String name) {
      return new String(Character.toChars(name.codePointAt(0))) + ".";
    }
  }

  public record Address(String line1, String line2, String city, String state, String postalCode) {}

  public record Details(
      Name name,
      LocalDate birthDate,
      Sex sex,
      Address address,
      String phone,
      String email,
      Name guarantor) {}

  public record Estimate(long cents, LocalDate on) {}
}
