package io.claimbuoy.platform.tenancy;

import static java.util.stream.Collectors.joining;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record TenantScope(UUID tenant, UUID actor, boolean allPractices, Set<UUID> practices) {

  public static final UUID SYSTEM = UUID.fromString("00000000-0000-7000-8000-000000000001");

  public TenantScope {
    Objects.requireNonNull(tenant);
    practices = Set.copyOf(practices);
  }

  public static TenantScope wholeTenant(UUID tenant) {
    return new TenantScope(tenant, null, true, Set.of());
  }

  public static TenantScope system(UUID actor) {
    return new TenantScope(SYSTEM, actor, false, Set.of());
  }

  public TenantScope withEveryPractice() {
    return new TenantScope(tenant, actor, true, Set.of());
  }

  public String practiceSetting() {
    return allPractices ? "*" : practices.stream().map(UUID::toString).collect(joining(","));
  }
}
