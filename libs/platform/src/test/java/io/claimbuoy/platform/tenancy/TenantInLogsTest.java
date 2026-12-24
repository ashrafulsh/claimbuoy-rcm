package io.claimbuoy.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TenantInLogsTest {

  @Test
  void aLineNamesTheTenantItWasWrittenFor() {
    UUID outer = UUID.randomUUID();
    UUID inner = UUID.randomUUID();

    TenantContext.run(
        TenantScope.wholeTenant(outer),
        () -> {
          assertThat(logged()).isEqualTo(outer.toString());
          TenantContext.run(
              TenantScope.wholeTenant(inner),
              () -> assertThat(logged()).isEqualTo(inner.toString()));
          assertThat(logged()).isEqualTo(outer.toString());
        });

    assertThat(logged()).isNull();
  }

  @Test
  void aFailureLeavesNoTenantBehind() {
    assertThatThrownBy(
            () ->
                TenantContext.run(
                    TenantScope.wholeTenant(UUID.randomUUID()),
                    () -> {
                      throw new IllegalStateException();
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(logged()).isNull();
  }

  private static String logged() {
    return MDC.get("tenant_id");
  }
}
