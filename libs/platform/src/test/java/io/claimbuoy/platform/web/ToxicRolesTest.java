package io.claimbuoy.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ToxicRolesTest {

  private static final Permissions PERMISSIONS = Permissions.load();

  @ParameterizedTest
  @CsvSource({
    "POSTER, FINANCE_MANAGER",
    "BILLER, FINANCE_MANAGER",
    "TENANT_ADMIN, FRONT_DESK",
    "TENANT_ADMIN, BILLER",
    "TENANT_ADMIN, POSTER",
    "TENANT_ADMIN, BILLING_MANAGER",
    "TENANT_ADMIN, FINANCE_MANAGER",
    "AUDITOR, FRONT_DESK",
    "AUDITOR, CODER",
    "AUDITOR, BILLER",
    "AUDITOR, POSTER",
    "AUDITOR, BILLING_MANAGER",
    "AUDITOR, FINANCE_MANAGER",
    "AUDITOR, TENANT_ADMIN",
    "PLATFORM_ADMIN, TENANT_ADMIN",
    "PLATFORM_ADMIN, BILLER"
  })
  void pairIsNamedInBothOrders(String one, String other) {
    for (List<String> order : List.of(List.of(one, other), List.of(other, one))) {
      assertThat(PERMISSIONS.clash(new LinkedHashSet<>(order)).orElseThrow())
          .containsExactlyInAnyOrder(one, other);
    }
  }

  @Test
  void pairIsFoundAmongMoreRoles() {
    assertThat(PERMISSIONS.clash(Set.of("CODER", "BILLER", "FINANCE_MANAGER"))).isPresent();
  }

  @Test
  void otherPairsAreAllowed() {
    assertThat(PERMISSIONS.clash(Set.of("BILLER", "POSTER", "CODER"))).isEmpty();
    assertThat(PERMISSIONS.clash(Set.of("BILLING_MANAGER", "FINANCE_MANAGER"))).isEmpty();
    assertThat(PERMISSIONS.clash(Set.of("AUDITOR"))).isEmpty();
  }
}
