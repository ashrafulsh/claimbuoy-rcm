package io.claimbuoy.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class PermissionMatrixTest {

  private static final Path PAGE = Path.of("../../docs/security/permissions.md");
  private static final Permissions PERMISSIONS = Permissions.load();

  @Test
  void pageShowsWhatTheFileSays() throws IOException {
    List<List<String>> table =
        Files.readAllLines(PAGE).stream()
            .dropWhile(line -> !line.startsWith("| Permission"))
            .takeWhile(line -> line.startsWith("|"))
            .filter(line -> line.startsWith("| "))
            .map(line -> List.of(line.substring(2, line.length() - 2).split(" \\| ")))
            .toList();
    List<String> roles = table.getFirst().subList(1, table.getFirst().size());
    assertThat(roles).isEqualTo(PERMISSIONS.roles());

    Map<String, Set<String>> documented = new TreeMap<>();
    roles.forEach(role -> documented.put(role, new TreeSet<>()));
    for (List<String> row : table.subList(1, table.size())) {
      for (int column = 1; column < row.size(); column++) {
        for (String action : actions(row.get(column))) {
          documented.get(roles.get(column - 1)).add(row.getFirst() + "." + action);
        }
      }
    }

    documented.forEach(
        (role, permissions) ->
            assertThat(PERMISSIONS.of(List.of(role)))
                .as(role)
                .containsExactlyInAnyOrderElementsOf(permissions));
  }

  @Test
  void anAmountHasALimitForSomeRoles() {
    assertThat(PERMISSIONS.allows(List.of("BILLING_MANAGER"), "writeoff.approve", 50_000)).isTrue();
    assertThat(PERMISSIONS.allows(List.of("BILLING_MANAGER"), "writeoff.approve", 50_001))
        .isFalse();
    assertThat(PERMISSIONS.allows(List.of("FINANCE_MANAGER"), "writeoff.approve", 50_001)).isTrue();
    assertThat(PERMISSIONS.allows(List.of("POSTER"), "writeoff.approve", 1)).isFalse();
    assertThat(PERMISSIONS.allows(List.of("POSTER", "BILLING_MANAGER"), "writeoff.approve", 50_001))
        .isFalse();
  }

  @Test
  void eachRoleKeepsToItsWork() {
    assertThat(PERMISSIONS.of(List.of("FRONT_DESK")))
        .contains("patient.write", "claim.read")
        .doesNotContain("claim.write", "user.read", "posting.read");
    assertThat(PERMISSIONS.of(List.of("AUDITOR")))
        .contains("audit.read", "claim.read")
        .noneMatch(name -> name.endsWith(".approve"))
        .doesNotContain("claim.write");
    assertThat(PERMISSIONS.of(List.of("TENANT_ADMIN")))
        .contains("user.write", "practice.write")
        .doesNotContain("patient.read", "claim.read", "tenant.read");
    assertThat(PERMISSIONS.of(List.of("PLATFORM_ADMIN")))
        .containsExactlyInAnyOrder(
            "tenant.read", "tenant.write", "platform.queue.read", "platform.queue.write");
    assertThat(PERMISSIONS.of(List.of("NOBODY"))).isEmpty();
  }

  private static List<String> actions(String cell) {
    return cell.equals("-") ? List.of() : List.of(cell.split(", "));
  }
}
