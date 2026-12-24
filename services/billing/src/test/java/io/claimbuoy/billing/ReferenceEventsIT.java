package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class ReferenceEventsIT {

  private static final String TOPIC = "cb.billing.reference.v1";
  private static final String PRACTICES = "/api/billing/v1/practices";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  @Test
  void practiceIsAnnouncedWithEveryChange() {
    Office office = new Office(database, transactions);
    Api admin = new Api(port, office.with("TENANT_ADMIN").token());

    UUID id = admin.post(PRACTICES, practice("Quill Family", true)).id();
    Answer changed =
        admin.send(
            "PUT", PRACTICES + "/" + id, practice("Quill and Sons", false), "If-Match", "\"0\"");
    Answer late =
        admin.send("PUT", PRACTICES + "/" + id, practice("Too late", false), "If-Match", "\"0\"");

    assertThat(changed.status()).isEqualTo(200);
    assertThat(late.status()).isEqualTo(412);
    List<JsonNode> events = announced(office.tenant);
    assertThat(events)
        .allSatisfy(
            event -> {
              assertThat(event.path("eventType").asString()).isEqualTo("PracticeChanged");
              assertThat(event.path("practiceId").asString()).isEqualTo(id.toString());
            });
    assertThat(events)
        .extracting(
            event -> event.path("payload").path("name").asString(),
            event -> event.path("payload").path("version").asInt())
        .containsExactly(tuple("Quill Family", 0), tuple("Quill and Sons", 1));
  }

  @Test
  void newTenantIsAnnounced() {
    String username = "ref." + UUID.randomUUID().toString().substring(0, 8);
    Api platform = new Api(port, SignedTokens.LOCAL.platformAdmin());

    Answer added =
        platform.post(
            "/api/billing/v1/tenants",
            Map.of(
                "name",
                "Tenant " + username,
                "administrator",
                Map.of(
                    "username",
                    username,
                    "name",
                    "Ivo Marsh",
                    "email",
                    username + "@claimbuoy.example",
                    "password",
                    "first-password-1")));

    assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
    JsonNode event = announced(added.id()).getFirst();
    assertThat(event.path("eventType").asString()).isEqualTo("TenantChanged");
    assertThat(event.path("payload").toString()).isEqualTo("{\"status\":\"ACTIVE\",\"version\":0}");
  }

  private static Map<String, Object> practice(String name, boolean isNew) {
    return isNew
        ? Map.of("code", "QFP", "name", name, "npi", "9000000015", "timeZone", "America/Chicago")
        : Map.of(
            "name", name, "npi", "9000000015", "timeZone", "America/Chicago", "status", "ACTIVE");
  }

  private List<JsonNode> announced(UUID tenant) {
    return TenantContext.<List<JsonNode>, RuntimeException>call(
        TenantScope.wholeTenant(tenant),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql(
                                "select payload::text from outbox where destination = ? order by seq")
                            .param(TOPIC)
                            .query(String.class)
                            .list()
                            .stream()
                            .peek(
                                text ->
                                    assertThat(EventContract.faults(TOPIC, text))
                                        .as(text)
                                        .isEmpty())
                            .map(text -> JsonMapper.shared().readTree(text))
                            .toList()));
  }
}
