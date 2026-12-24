package io.claimbuoy.billing.domain;

import java.util.Set;
import java.util.UUID;

public record Person(
    UUID id,
    UUID subject,
    String username,
    String name,
    String email,
    Status status,
    Set<String> roles,
    boolean allPractices,
    Set<UUID> practices,
    int version) {

  public Person {
    roles = Set.copyOf(roles);
    practices = Set.copyOf(practices);
  }

  public enum Status {
    ACTIVE,
    DEACTIVATED
  }
}
