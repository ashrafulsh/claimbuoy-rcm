package io.claimbuoy.billing.domain;

import java.util.UUID;

public record Practice(
    UUID id, String code, String name, String npi, String timeZone, Status status, int version) {

  public enum Status {
    ACTIVE,
    CLOSED
  }
}
