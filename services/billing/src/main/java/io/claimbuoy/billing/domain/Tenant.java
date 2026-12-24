package io.claimbuoy.billing.domain;

import java.util.UUID;

public record Tenant(UUID id, String name, Status status) {

  public enum Status {
    ACTIVE,
    SUSPENDED
  }
}
