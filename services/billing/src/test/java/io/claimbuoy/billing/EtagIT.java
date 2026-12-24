package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import java.util.List;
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
class EtagIT {

  private static final String PRACTICES = "/api/billing/v1/practices";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Api api;
  private String address;

  @BeforeEach
  void openAnOfficeWithOnePractice() {
    Office office = new Office(database, transactions);
    api = new Api(port, office.with("TENANT_ADMIN").token());
    address = PRACTICES + "/" + office.practice("QFP");
  }

  @Test
  void staleUpdateIsRefused() {
    String read = api.get(address).tag();
    Answer first = change(read, "First");

    Answer second = change(read, "Second");

    assertThat(first.status()).isEqualTo(200);
    assertThat(first.tag()).isNotEqualTo(read);
    assertThat(second.status()).isEqualTo(412);
    assertThat(second.problem()).isEqualTo("changed-meanwhile");
    assertThat(second.body().path("currentVersion").asInt()).isEqualTo(1);
    assertThat(api.get(address).body().path("name").asString()).isEqualTo("First");
  }

  @Test
  void updateWithoutTheVersionIsRefused() {
    Answer answer = api.send("PUT", address, change("Other"));

    assertThat(answer.status()).isEqualTo(428);
    assertThat(answer.problem()).isEqualTo("if-match-missing");
  }

  @Test
  void onlyOneOfManyUpdatesOfTheSameVersionWins() {
    String read = api.get(address).tag();

    List<Answer> answers = Api.together(8, () -> change(read, "Name " + UUID.randomUUID()));

    assertThat(answers).extracting(Answer::status).containsOnlyOnce(200).containsOnly(200, 412);
    assertThat(api.get(address).tag()).isEqualTo("\"1\"");
  }

  @Test
  void wrongFieldsAreNamedOneByOne() {
    Answer answer =
        api.send(
            "PUT",
            address,
            Map.of("name", " ", "npi", "12", "timeZone", "Mars/Olympus"),
            "If-Match",
            "\"0\"");

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.problem()).isEqualTo("fields-invalid");
    assertThat(answer.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/name", "#/npi", "#/timeZone", "#/status");
  }

  @Test
  void codeIsUsedOncePerTenant() {
    Answer twice = api.post(PRACTICES, IdempotencyIT.practice("QFP"));
    Office other = new Office(database, transactions);
    Answer elsewhere =
        api.as(other.with("TENANT_ADMIN").token()).post(PRACTICES, IdempotencyIT.practice("QFP"));

    assertThat(twice.status()).isEqualTo(422);
    assertThat(twice.problem()).isEqualTo("code-taken");
    assertThat(twice.body().path("errors").findValuesAsString("pointer")).containsExactly("#/code");
    assertThat(elsewhere.status()).isEqualTo(201);
  }

  private Answer change(String tag, String name) {
    return api.send("PUT", address, change(name), "If-Match", tag);
  }

  private static Map<String, Object> change(String name) {
    return Map.of(
        "name", name, "npi", "9000000015", "timeZone", "America/Denver", "status", "ACTIVE");
  }
}
