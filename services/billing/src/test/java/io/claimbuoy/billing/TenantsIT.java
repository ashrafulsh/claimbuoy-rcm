package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.testkit.KeycloakAdmin;
import io.claimbuoy.testkit.SignedTokens;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class TenantsIT {

  private static final String TENANTS = "/api/billing/v1/tenants";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Api platform;
  private KeycloakAdmin keycloak;
  private String username;

  @BeforeEach
  void signInAsThePlatform() {
    platform = new Api(port, SignedTokens.LOCAL.platformAdmin());
    keycloak = new KeycloakAdmin();
    username = "gil." + UUID.randomUUID().toString().substring(0, 8);
  }

  @Test
  void newTenantHasAnAdministratorWhoCanWorkAtOnce() {
    Answer added = platform.post(TENANTS, tenant("Tenant " + username));

    assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
    UUID subject = UUID.fromString((String) keycloak.account(username).get("id"));
    Api administrator = platform.as(SignedTokens.LOCAL.person(added.id(), subject, "TENANT_ADMIN"));
    Answer users = administrator.get("/api/billing/v1/users");
    assertThat(users.body().path("items").findValuesAsString("username")).containsExactly(username);
    Answer me = administrator.get("/api/billing/v1/me");
    assertThat(me.body().path("tenant").path("name").asString()).isEqualTo("Tenant " + username);
    assertThat(me.body().path("permissions").toString()).contains("user.write");
  }

  @Test
  void refusedAdministratorLeavesNoTenant() {
    String name = "Tenant " + username;
    Map<String, Object> wanted = tenant(name);
    wanted.put(
        "administrator",
        Map.of("username", "X", "name", "Gil", "email", "none", "password", "short"));

    Answer answer = platform.post(TENANTS, wanted);

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.body().path("errors").findValuesAsString("pointer"))
        .containsExactly(
            "#/administrator/username", "#/administrator/email", "#/administrator/password");
    assertThat(
            database
                .sql("select count(*) from tenant_registry where name = ?")
                .param(name)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void nameIsUsedOnce() {
    platform.post(TENANTS, tenant("Tenant " + username));

    Answer answer = platform.post(TENANTS, tenant("Tenant " + username));

    assertThat(answer.problem()).isEqualTo("name-taken");
  }

  @Test
  void platformAdministratorHasNoTenantAndNoPractice() {
    Answer me = platform.get("/api/billing/v1/me");

    assertThat(me.status()).isEqualTo(200);
    assertThat(me.body().has("tenant")).isFalse();
    assertThat(me.body().path("practices").isEmpty()).isTrue();
  }

  @Test
  void suspendedTenantIsLockedOut() {
    Office office = new Office(database, transactions);
    database
        .sql("update tenant_registry set status = 'SUSPENDED' where id = ?")
        .param(office.tenant)
        .update();

    Answer me = platform.as(office.with("BILLER").token()).get("/api/billing/v1/me");

    assertThat(me.status()).isEqualTo(403);
    assertThat(me.problem()).isEqualTo("no-access");
  }

  private Map<String, Object> tenant(String name) {
    return new HashMap<>(
        Map.of(
            "name",
            name,
            "administrator",
            Map.of(
                "username",
                username,
                "name",
                "Gil Farrow",
                "email",
                username + "@claimbuoy.example",
                "password",
                "first-password-1")));
  }
}
