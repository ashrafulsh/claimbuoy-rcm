package io.claimbuoy.platform.web;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.Contracts;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

public final class Operations {

  private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

  private final Map<String, Operation> byId;

  Operations(Map<String, Object> contract) {
    Map<String, Map<String, Object>> paths = child(contract, "paths");
    this.byId =
        paths.entrySet().stream()
            .flatMap(path -> of(path.getKey(), path.getValue()))
            .collect(toMap(Operation::id, Function.identity()));
  }

  public static Operations of(String service) {
    String file = "openapi/" + service + ".yaml";
    return new Operations(Contracts.exists(file) ? Contracts.read(file) : Map.of());
  }

  public Collection<Operation> all() {
    return byId.values();
  }

  Operation named(String id) {
    Operation operation = byId.get(id);
    if (operation == null) {
      throw new IllegalStateException(id + " is not in the contract of this service");
    }
    return operation;
  }

  private static Stream<Operation> of(String path, Map<String, Object> methods) {
    return methods.keySet().stream()
        .filter(METHODS::contains)
        .map(method -> operation(path, method, child(methods, method)));
  }

  private static Operation operation(String path, String method, Map<String, Object> content) {
    return new Operation(
        (String) content.get("operationId"),
        method.toUpperCase(Locale.ROOT),
        path,
        (String) content.get("x-permission"),
        list(content.get("x-callers")),
        method.equals("post") && !Boolean.TRUE.equals(content.get("x-repeatable")));
  }

  @SuppressWarnings("unchecked")
  private static List<String> list(Object value) {
    return value == null ? List.of() : (List<String>) value;
  }

  @SuppressWarnings("unchecked")
  private static <T> Map<String, T> child(Map<String, ?> parent, String name) {
    return (Map<String, T>) (Map<String, ?>) parentChild(parent, name);
  }

  private static Object parentChild(Map<String, ?> parent, String name) {
    Object found = parent.get(name);
    return found == null ? Map.of() : found;
  }
}
