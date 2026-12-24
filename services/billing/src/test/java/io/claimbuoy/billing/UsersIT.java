package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.testkit.KeycloakAdmin;
import io.claimbuoy.testkit.LocalService;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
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
class UsersIT {

  private static final String USERS = "/api/billing/v1/users";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Api api;
  private KeycloakAdmin keycloak;
  private String username;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    api = new Api(port, office.with("TENANT_ADMIN").token());
    keycloak = new KeycloakAdmin();
    username = "new." + UUID.randomUUID().toString().substring(0, 8);
  }

  @AfterEach
  void bringKeycloakBack() {
    LocalService.IDENTITY.resume();
  }

  @Test
  void newPersonHasAnAccountWithTheirRolesAndTenant() {
    UUID practice = office.practice("QFP");

    Answer added = add(person(List.of("BILLER", "CODER"), practice));

    assertThat(added.status()).as(added.body().toString()).isEqualTo(201);
    assertThat(added.body().path("practiceIds").get(0).asString()).isEqualTo(practice.toString());
    assertThat(keycloak.roles(username)).contains("BILLER", "CODER").doesNotContain("POSTER");
    assertThat(keycloak.account(username).get("requiredActions").toString())
        .contains("UPDATE_PASSWORD");
    assertThat(keycloak.account(username).get("attributes"))
        .isEqualTo(Map.of("tenant_id", List.of(office.tenant.toString())));
    assertThat(added.response().body()).doesNotContain("first-password-1");
  }

  @Test
  void personIsNotKeptWhenKeycloakIsAway() {
    long before = office.count("app_user");
    LocalService.IDENTITY.pause();

    Answer answer = add(person(List.of("BILLER")));

    assertThat(answer.status()).isEqualTo(503);
    assertThat(answer.problem()).isEqualTo("sign-in-unavailable");
    assertThat(office.count("app_user")).isEqualTo(before);
    LocalService.IDENTITY.resume();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(() -> assertThat(add(person(List.of("BILLER"))).status()).isEqualTo(201));
  }

  @Test
  void accountIsRemovedWhenThePersonCannotBeStored() {
    Map<String, Object> known = person(List.of("BILLER"));
    known.put("username", "u" + office.with("BILLER").subject());

    Answer refused = add(known);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.problem()).isEqualTo("username-taken");
    assertThat(keycloak.knows((String) known.get("username"))).isFalse();
  }

  @Test
  void nameThatCannotBeStoredIsRefusedBeforeAnAccountIsOpened() {
    Map<String, Object> wrong = person(List.of("BILLER"));
    wrong.put("name", "zero \u0000 byte");

    assertThat(add(wrong).status()).isEqualTo(400);
    assertThat(keycloak.knows(username)).isFalse();
  }

  @Test
  void takenUserNameIsRefusedAndTheOtherAccountStays() {
    keycloak.create(
        Map.of(
            "username",
            username,
            "enabled",
            true,
            "attributes",
            Map.of("tenant_id", List.of(UUID.randomUUID().toString()))));
    Object other = keycloak.account(username).get("id");

    Answer answer = add(person(List.of("BILLER")));

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.problem()).isEqualTo("username-taken");
    assertThat(keycloak.account(username).get("id")).isEqualTo(other);
  }

  @Test
  void unfinishedAccountOfTheSameTenantIsReplaced() {
    keycloak.create(
        Map.of(
            "username",
            username,
            "enabled",
            true,
            "attributes",
            Map.of("tenant_id", List.of(office.tenant.toString()))));

    assertThat(add(person(List.of("BILLER"))).status()).isEqualTo(201);
    assertThat(keycloak.roles(username)).contains("BILLER");
  }

  @Test
  void twoAddsOfOneNameLeaveOnePersonWhoCanSignIn() {
    for (int round = 0; round < 5; round++) {
      username = "twin." + UUID.randomUUID().toString().substring(0, 8);

      List<Answer> answers = Api.together(2, () -> add(person(List.of("BILLER"))));

      assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(201, 422);
      UUID subject =
          office.inside(
              () ->
                  database
                      .sql("select subject from app_user where username = ?")
                      .param(username)
                      .query(UUID.class)
                      .single());
      assertThat(keycloak.account(username).get("id")).isEqualTo(subject.toString());
    }
  }

  @Test
  void addressOfAnotherCompanyIsNotGivenAway() {
    Office other = new Office(database, transactions);
    assertThat(add(person(List.of("BILLER"))).status()).isEqualTo(201);
    Map<String, Object> sameAddress = person(List.of("BILLER"));
    sameAddress.put("username", username + "x");

    Answer answer = api.as(other.with("TENANT_ADMIN").token()).post(USERS, sameAddress);

    assertThat(answer.status()).as(answer.body().toString()).isEqualTo(201);
  }

  @Test
  void whatKeycloakRefusesIsAFaultOfTheField() {
    Map<String, Object> password = person(List.of("BILLER"));
    password.put("password", username + ".long");
    password.put("username", username + ".long");
    Map<String, Object> name = person(List.of("BILLER"));
    name.put("name", "Ruth \"Ruthie\" Okafor");

    for (Map.Entry<String, Map<String, Object>> wrong :
        Map.of("#/password", password, "#/name", name).entrySet()) {
      Answer answer = add(wrong.getValue());

      assertThat(answer.status()).as(answer.body().toString()).isEqualTo(422);
      assertThat(answer.body().path("errors").findValuesAsString("pointer"))
          .containsExactly(wrong.getKey());
    }
  }

  @Test
  void roleChangeThatKeycloakMissedIsFinishedByTheNextTry() {
    UUID id = add(person(List.of("BILLER"))).id();
    String read = api.get(USERS + "/" + id).tag();
    LocalService.IDENTITY.pause();

    Answer missed = roles(id, List.of("CODER"), read);

    assertThat(missed.status()).isEqualTo(503);
    assertThat(missed.problem()).isEqualTo("sign-in-behind");
    assertThat(api.get(USERS + "/" + id).body().path("roles").get(0).asString()).isEqualTo("CODER");
    LocalService.IDENTITY.resume();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(() -> assertThat(roles(id, List.of("CODER"), read).status()).isEqualTo(200));
    assertThat(keycloak.roles(username)).contains("CODER").doesNotContain("BILLER");
    assertThat(keycloak.signedOutTimes(username)).isPositive();
  }

  @Test
  void accountThatKeycloakDidNotCloseIsClosedByTheNextTry() {
    UUID id = add(person(List.of("BILLER"))).id();
    String subject = (String) keycloak.account(username).get("id");
    Api leaver =
        api.as(SignedTokens.LOCAL.person(office.tenant, UUID.fromString(subject), "BILLER"));
    LocalService.IDENTITY.pause();

    Answer missed = api.post(USERS + "/" + id + "/deactivate", "");

    assertThat(missed.status()).isEqualTo(503);
    assertThat(missed.problem()).isEqualTo("sign-in-behind");
    assertThat(leaver.get("/api/billing/v1/me").problem()).isEqualTo("no-access");
    LocalService.IDENTITY.resume();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(
            () ->
                assertThat(api.post(USERS + "/" + id + "/deactivate", "").status()).isEqualTo(200));
    assertThat(keycloak.account(username).get("enabled")).isEqualTo(false);
  }

  @Test
  void slowKeycloakDoesNotStopTheOtherWork() {
    String token = office.with("BILLER").token();
    LocalService.IDENTITY.pause();
    try (ExecutorService threads = Executors.newFixedThreadPool(12)) {
      List<Future<Answer>> adds =
          IntStream.range(0, 12)
              .mapToObj(
                  number -> {
                    Map<String, Object> wanted = person(List.of("BILLER"));
                    wanted.put("username", username + "." + number);
                    return threads.submit(() -> add(wanted));
                  })
              .toList();
      await().until(() -> adds.stream().anyMatch(Future::isDone));

      Answer other = api.as(token).get("/api/billing/v1/me");

      assertThat(other.status()).as(other.body().toString()).isEqualTo(200);
      assertThat(adds).extracting(add -> add.get().status()).containsOnly(503);
      assertThat(adds).extracting(add -> add.get().problem()).contains("accounts-busy");
    }
  }

  @Test
  void personWhoseAccountIsGoneCanOnlyBeDeactivated() {
    UUID id = office.with("BILLER").id();

    Answer changed = roles(id, List.of("CODER"), api.get(USERS + "/" + id).tag());

    assertThat(changed.status()).as(changed.body().toString()).isEqualTo(409);
    assertThat(changed.problem()).isEqualTo("account-missing");
    assertThat(api.post(USERS + "/" + id + "/deactivate", "").status()).isEqualTo(200);
  }

  @Test
  void waitingForALockEndsBeforeTheConnectionDoes() {
    UUID id = office.with("BILLER").id();
    office.inside(
        () -> {
          database
              .sql("select id from tenant_registry where id = ? for update")
              .param(office.tenant)
              .query(UUID.class)
              .single();
          Answer answer = api.post(USERS + "/" + id + "/deactivate", "");

          assertThat(answer.status()).as(answer.body().toString()).isEqualTo(409);
          assertThat(answer.problem()).isEqualTo("changing-now");
          return id;
        });
  }

  @Test
  void practicesOfOthersAreShownWholeToAReaderWithFewerPractices() {
    UUID one = office.practice("QFP");
    UUID two = office.practice("MGO");
    Worker colleague = office.worker(List.of("BILLER"), false, one, two);
    Api manager = api.as(office.worker(List.of("BILLING_MANAGER"), false, one).token());

    Answer single = manager.get(USERS + "/" + colleague.id());
    Answer list = manager.get(USERS);

    assertThat(single.body().path("practiceIds")).hasSize(2);
    assertThat(list.body().path("items"))
        .filteredOn(item -> item.path("id").asString().equals(colleague.id().toString()))
        .singleElement()
        .satisfies(item -> assertThat(item.path("practiceIds")).hasSize(2));
    assertThat(manager.get("/api/billing/v1/practices/" + two).status()).isEqualTo(404);
  }

  @Test
  void toxicPairIsRefusedByNameInBothOrders() {
    for (List<String> pair :
        List.of(List.of("POSTER", "FINANCE_MANAGER"), List.of("FINANCE_MANAGER", "POSTER"))) {
      Answer added = add(person(pair));
      Worker poster = office.with("POSTER");
      Answer changed = roles(poster.id(), pair);

      for (Answer answer : List.of(added, changed)) {
        assertThat(answer.status()).isEqualTo(422);
        assertThat(answer.problem()).isEqualTo("toxic-role-pair");
        assertThat(answer.body().path("detail").asString())
            .contains("FINANCE_MANAGER")
            .contains("POSTER");
      }
    }
    assertThat(keycloak.knows(username)).isFalse();
  }

  @Test
  void platformRoleCannotBeGiven() {
    Answer answer = add(person(List.of("PLATFORM_ADMIN")));

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/roles");
  }

  @Test
  void roleChangeReachesKeycloakEndsTheSessionsAndCountsAtOnce() {
    UUID id = add(person(List.of("BILLER"))).id();
    String subject = (String) keycloak.account(username).get("id");
    Api changedPerson =
        api.as(
            SignedTokens.LOCAL.person(
                office.tenant, UUID.fromString(subject), "BILLER", "BILLING_MANAGER"));
    assertThat(changedPerson.get(USERS).status()).isEqualTo(403);

    Answer changed = roles(id, List.of("BILLING_MANAGER"));

    assertThat(changed.status()).as(changed.body().toString()).isEqualTo(200);
    assertThat(keycloak.roles(username)).contains("BILLING_MANAGER").doesNotContain("BILLER");
    assertThat(keycloak.signedOutTimes(username)).isEqualTo(1);
    assertThat(changedPerson.get(USERS).status()).isEqualTo(200);
  }

  @Test
  void roleInTheTokenOnlyIsNotEnough() {
    Worker biller = office.with("BILLER");
    String token = SignedTokens.LOCAL.person(office.tenant, biller.subject(), "TENANT_ADMIN");

    assertThat(api.as(token).get(USERS).status()).isEqualTo(403);
  }

  @Test
  void practiceChangeCountsAtOnce() {
    UUID practice = office.practice("QFP");
    Worker manager = office.worker(List.of("BILLING_MANAGER"), false);
    String address = "/api/billing/v1/practices/" + practice;
    assertThat(api.as(manager.token()).get(address).status()).isEqualTo(404);

    Answer changed =
        api.send(
            "PUT",
            USERS + "/" + manager.id() + "/practices",
            Map.of("allPractices", false, "practiceIds", List.of(practice)),
            "If-Match",
            "\"0\"");

    assertThat(changed.status()).as(changed.body().toString()).isEqualTo(200);
    assertThat(api.as(manager.token()).get(address).status()).isEqualTo(200);
  }

  @Test
  void practiceOfAnotherTenantCannotBeGiven() {
    UUID foreign = new Office(database, transactions).practice("OQM");
    Worker biller = office.with("BILLER");

    Answer answer =
        api.send(
            "PUT",
            USERS + "/" + biller.id() + "/practices",
            Map.of("allPractices", false, "practiceIds", List.of(foreign)),
            "If-Match",
            "\"0\"");

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/practiceIds");
  }

  @Test
  void deactivatedPersonIsLockedOutAtOnce() {
    UUID id = add(person(List.of("BILLER"))).id();
    String subject = (String) keycloak.account(username).get("id");
    Api leaver =
        api.as(SignedTokens.LOCAL.person(office.tenant, UUID.fromString(subject), "BILLER"));
    assertThat(leaver.get("/api/billing/v1/me").status()).isEqualTo(200);

    Answer closed = api.post(USERS + "/" + id + "/deactivate", "");

    assertThat(closed.status()).isEqualTo(200);
    assertThat(closed.body().path("status").asString()).isEqualTo("DEACTIVATED");
    assertThat(leaver.get("/api/billing/v1/me").problem()).isEqualTo("no-access");
    assertThat(keycloak.account(username).get("enabled")).isEqualTo(false);
    assertThat(roles(id, List.of("CODER")).status()).isIn(409, 412);
  }

  @Test
  void lastAdministratorStays() {
    Worker only = office.with("TENANT_ADMIN");

    Answer closed = api.post(USERS + "/" + only.id() + "/deactivate", "");
    Answer changed = roles(only.id(), List.of("BILLER"));

    assertThat(closed.problem()).isEqualTo("last-administrator");
    assertThat(changed.problem()).isEqualTo("last-administrator");
  }

  @Test
  void twoAdministratorsCannotRemoveEachOtherAtTheSameTime() {
    Worker one = office.with("TENANT_ADMIN");
    Worker two = office.worker(List.of("TENANT_ADMIN"), true);
    List<UUID> ids = List.of(one.id(), two.id());
    AtomicInteger next = new AtomicInteger();
    Callable<Answer> removal =
        () -> api.post(USERS + "/" + ids.get(next.getAndIncrement()) + "/deactivate", "");

    List<Answer> answers = Api.together(2, removal);

    assertThat(answers).extracting(Answer::status).containsOnlyOnce(200);
  }

  @Test
  void personOfAnotherTenantLooksLikeAMissingOne() {
    Worker foreign = new Office(database, transactions).with("BILLER");

    assertThat(api.get(USERS + "/" + foreign.id()).status()).isEqualTo(404);
    assertThat(roles(foreign.id(), List.of("CODER")).status()).isEqualTo(404);
    assertThat(api.post(USERS + "/" + foreign.id() + "/deactivate", "").status()).isEqualTo(404);
  }

  @Test
  void listIsReadPageByPage() {
    for (int person = 0; person < 4; person++) {
      office.worker(List.of("BILLER"), true);
    }

    Answer first = api.get(USERS + "?limit=3");
    Answer second = api.get(USERS + "?limit=3&cursor=" + first.body().path("next").asString());

    List<String> names = first.body().path("items").findValuesAsString("username");
    names.addAll(second.body().path("items").findValuesAsString("username"));
    assertThat(names).hasSize(5).isSorted().doesNotHaveDuplicates();
    assertThat(second.body().has("next")).isFalse();
    assertThat(api.get(USERS + "?limit=0").status()).isEqualTo(400);
    assertThat(api.get(USERS + "?cursor=***").problem()).isEqualTo("cursor-invalid");
  }

  private Answer add(Map<String, Object> person) {
    return api.post(USERS, person);
  }

  private Answer roles(UUID id, List<String> roles) {
    return roles(
        id,
        roles,
        api.get(USERS + "/" + id).response().headers().firstValue("ETag").orElse("\"0\""));
  }

  private Answer roles(UUID id, List<String> roles, String read) {
    return api.send("PUT", USERS + "/" + id + "/roles", Map.of("roles", roles), "If-Match", read);
  }

  private Map<String, Object> person(List<String> roles, UUID... practices) {
    return new HashMap<>(
        Map.of(
            "username",
            username,
            "name",
            "Bo Ardell",
            "email",
            username + "@claimbuoy.example",
            "password",
            "first-password-1",
            "roles",
            roles,
            "allPractices",
            false,
            "practiceIds",
            List.of(practices)));
  }
}
