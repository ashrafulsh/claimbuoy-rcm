package io.claimbuoy.platform.web;

import static java.util.stream.Collectors.toUnmodifiableSet;

import io.claimbuoy.platform.Contracts;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public final class Permissions {

  public static final String PLATFORM_ADMIN = "PLATFORM_ADMIN";
  public static final String TENANT_ADMIN = "TENANT_ADMIN";

  private static final String NONE = "-";

  private final List<String> roles;
  private final Map<String, Set<String>> ofRole = new HashMap<>();
  private final List<Set<String>> neverTogether = new ArrayList<>();
  private final Set<String> secondFactor;
  private final Map<String, Map<String, Integer>> limits;

  Permissions(Map<String, Object> file) {
    this.roles = get(file, "roles");
    Map<String, List<String>> levels = get(file, "levels");
    Map<String, List<String>> groups = get(file, "groups");
    this.secondFactor = Set.copyOf(this.<List<String>>get(file, "second_factor"));
    roles.forEach(role -> ofRole.put(role, new TreeSet<>()));
    groups.forEach(
        (group, row) -> {
          if (row.size() != roles.size()) {
            throw new IllegalStateException(group + " needs one level for each role");
          }
          for (int column = 0; column < row.size(); column++) {
            if (!NONE.equals(row.get(column))) {
              Set<String> held = ofRole.get(roles.get(column));
              levels.get(row.get(column)).forEach(action -> held.add(group + "." + action));
            }
          }
        });
    this.limits = get(file, "limits");
    this.<List<List<String>>>get(file, "never_together")
        .forEach(pair -> neverTogether.add(Set.copyOf(pair)));
    for (String alone : this.<List<String>>get(file, "always_alone")) {
      roles.stream()
          .filter(other -> !other.equals(alone))
          .map(other -> Set.of(alone, other))
          .filter(pair -> !neverTogether.contains(pair))
          .forEach(neverTogether::add);
    }
  }

  public static Permissions load() {
    return new Permissions(Contracts.read("permissions.yaml"));
  }

  public List<String> roles() {
    return roles;
  }

  public Set<String> of(Collection<String> held) {
    return held.stream()
        .flatMap(role -> ofRole.getOrDefault(role, Set.of()).stream())
        .collect(toUnmodifiableSet());
  }

  public boolean allows(Collection<String> held, String permission, long cents) {
    Map<String, Integer> most = limits.getOrDefault(permission, Map.of());
    return held.stream()
        .filter(role -> ofRole.getOrDefault(role, Set.of()).contains(permission))
        .anyMatch(role -> !most.containsKey(role) || cents <= most.get(role));
  }

  public List<Set<String>> neverTogether() {
    return List.copyOf(neverTogether);
  }

  public Optional<List<String>> clash(Set<String> wanted) {
    return neverTogether.stream()
        .filter(wanted::containsAll)
        .findFirst()
        .map(pair -> pair.stream().sorted().toList());
  }

  public boolean needsSecondFactor(String role) {
    return secondFactor.contains(role);
  }

  @SuppressWarnings("unchecked")
  private <T> T get(Map<String, Object> file, String name) {
    return (T) file.get(name);
  }
}
