package io.claimbuoy.billing.domain;

import java.util.UUID;

public record Provider(
    UUID id,
    UUID practiceId,
    String npi,
    String firstName,
    String lastName,
    String taxonomy,
    Status status,
    int version) {

  public enum Status {
    ACTIVE,
    INACTIVE
  }
}
