package io.claimbuoy.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OperationsTest {

  @Test
  void operationWithoutAPermissionIsRefused() {
    assertThatThrownBy(() -> contract("/api/billing/v1/claims", "get", Map.of()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("GET /api/billing/v1/claims");
  }

  @Test
  void internalOperationNamesItsCallersAndNoPermission() {
    assertThatThrownBy(() -> contract("/internal/v1/grants", "get", Map.of()))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                contract(
                    "/internal/v1/grants",
                    "get",
                    Map.of("x-callers", List.of("edi"), "x-permission", "claim.read")))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void postIsDoneOnceUnlessItSaysOtherwise() {
    Map<String, Object> allowed = Map.of("x-permission", "claim.write");

    assertThat(contract("/api/x", "post", allowed).named("one").once()).isTrue();
    assertThat(contract("/api/x", "put", allowed).named("one").once()).isFalse();
    assertThat(
            contract("/api/x", "post", Map.of("x-permission", "claim.write", "x-repeatable", true))
                .named("one")
                .once())
        .isFalse();
  }

  @Test
  void unknownOperationIsRefused() {
    assertThatThrownBy(() -> Operations.of("payersim").named("nothing"))
        .isInstanceOf(IllegalStateException.class);
  }

  private static Operations contract(String path, String method, Map<String, Object> content) {
    Map<String, Object> operation = new HashMap<>(content);
    operation.put("operationId", "one");
    return new Operations(Map.of("paths", Map.of(path, Map.of(method, operation))));
  }
}
