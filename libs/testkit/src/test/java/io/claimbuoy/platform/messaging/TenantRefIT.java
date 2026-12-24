package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.platform.reference.TenantRefs;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class TenantRefIT extends MessagingTest {

  private final UUID tenant = UUID.randomUUID();

  @Autowired private TransactionTemplate transaction;
  @Autowired private TenantRefs tenants;

  @Test
  void suspendedThenActive() {
    changed("ACTIVE", 0);
    awaitActive(true);
    changed("SUSPENDED", 1);
    awaitActive(false);
    changed("ACTIVE", 3);
    awaitActive(true);

    changed("SUSPENDED", 2);
    changedPractice(UUID.randomUUID(), "LAST", 0);

    await().atMost(PATIENCE).until(() -> names().contains("LAST 0"));
    assertThat(tenants.ids()).contains(tenant);
  }

  @Test
  void aPracticeKeepsItsNewestVersion() {
    UUID practice = UUID.randomUUID();

    changedPractice(practice, "ONE", 1);
    changedPractice(practice, "ONE", 3);
    await().atMost(PATIENCE).until(() -> names().contains("ONE 3"));
    changedPractice(practice, "ONE", 2);
    changedPractice(UUID.randomUUID(), "TWO", 0);

    await()
        .atMost(PATIENCE)
        .untilAsserted(() -> assertThat(names()).containsExactly("ONE 3", "TWO 0"));
  }

  @Test
  void ensuringATenantNeverChangesIt() {
    changed("SUSPENDED", 0);
    awaitKnown();

    TenantContext.run(
        TenantScope.wholeTenant(tenant),
        () -> transaction.executeWithoutResult(status -> tenants.ensureTenant(tenant)));

    assertThat(tenants.ids()).doesNotContain(tenant);
  }

  @Test
  void aWalkVisitsEachTenantAndNeverTheSystem() {
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    List<UUID> visited = new ArrayList<>();
    UUID other = UUID.randomUUID();
    TenantWalk walk = new TenantWalk(() -> List.of(tenant, TenantScope.SYSTEM, other), metrics);

    Runnable round =
        walk.each(
            "probe",
            () -> {
              visited.add(TenantContext.require().tenant());
              if (visited.size() == 1) {
                throw new IllegalStateException("failed on purpose");
              }
            });
    assertThat(metrics.get("cb.schedule.failed").counter().count()).isZero();
    round.run();

    assertThat(visited).containsExactly(tenant, other);
    assertThat(metrics.get("cb.schedule.failed").counter().count()).isEqualTo(1);
  }

  @Test
  void aWalkOverNobodyFails() {
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    TenantWalk walk = new TenantWalk(() -> List.of(TenantScope.SYSTEM), metrics);

    assertThatThrownBy(() -> walk.each("probe", () -> {}).run())
        .isInstanceOf(IllegalStateException.class);

    assertThat(metrics.get("cb.schedule.failed").counter().count()).isEqualTo(1);
  }

  private void changed(String status, int version) {
    publishIn(
        tenant,
        List.of(
            new Message(
                REFERENCE,
                "TenantChanged",
                tenant,
                null,
                Map.of("status", status, "version", version))));
  }

  private void changedPractice(UUID practice, String code, int version) {
    publishIn(
        tenant,
        List.of(
            new Message(
                REFERENCE,
                "PracticeChanged",
                practice,
                practice,
                Map.of(
                    "practiceId",
                    practice,
                    "code",
                    code,
                    "name",
                    code + " " + version,
                    "npi",
                    "1234567893",
                    "timeZone",
                    "America/New_York",
                    "version",
                    version))));
  }

  private void awaitActive(boolean active) {
    awaitKnown();
    await().atMost(PATIENCE).until(() -> tenants.ids().contains(tenant) == active);
  }

  private void awaitKnown() {
    await()
        .atMost(PATIENCE)
        .until(
            () ->
                database
                    .sql(
                        "select exists (select from tenant_ref where tenant_id = ? and version >= 0)")
                    .param(tenant)
                    .query(Boolean.class)
                    .single());
  }

  private List<String> names() {
    return effects.in(
        tenant,
        () ->
            database.sql("select name from practice_ref order by code").query(String.class).list());
  }
}
