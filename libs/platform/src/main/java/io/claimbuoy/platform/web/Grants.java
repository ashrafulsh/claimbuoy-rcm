package io.claimbuoy.platform.web;

import java.util.Set;
import java.util.UUID;

public record Grants(UUID user, Set<String> roles, boolean allPractices, Set<UUID> practices) {

  public Grants {
    roles = Set.copyOf(roles);
    practices = Set.copyOf(practices);
  }
}
