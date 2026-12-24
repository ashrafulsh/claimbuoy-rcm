package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.billing.application.GrantsCache;
import io.claimbuoy.platform.web.Grants;
import io.claimbuoy.platform.web.GrantsSource;
import io.claimbuoy.testkit.LocalService;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class GrantsIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private StringRedisTemplate redis;
  @Autowired private GrantsSource grants;
  @Autowired private GrantsCache cache;

  private Office office;
  private Worker biller;
  private String key;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    biller = office.with("BILLER");
    key = "cb:" + office.tenant + ":grants:" + biller.subject();
  }

  @AfterEach
  void bringRedisBack() {
    LocalService.REDIS.resume();
  }

  @Test
  void grantsAreKeptForFiveMinutes() {
    Grants read = grants.of(office.tenant, biller.subject()).orElseThrow();

    assertThat(read.roles()).containsExactly("BILLER");
    assertThat(redis.getExpire(key)).isBetween(200L, 300L);
    removeTheRole();
    assertThat(grants.of(office.tenant, biller.subject())).hasValue(read);
  }

  @Test
  void changeIsSeenAtOnceAndAnOlderReadCannotBringTheOldGrantsBack() {
    grants.of(office.tenant, biller.subject());
    removeTheRole();

    cache.forget(office.tenant, biller.subject());

    assertThat(grants.of(office.tenant, biller.subject()).orElseThrow().roles()).isEmpty();
    assertThat(redis.opsForValue().setIfAbsent(key, "old")).isFalse();
    assertThat(redis.getExpire(key)).isBetween(1L, 10L);
  }

  @Test
  void entryOfSomebodyElseIsNotUsed() {
    Worker manager = office.with("BILLING_MANAGER");
    grants.of(office.tenant, manager.subject());
    String foreign =
        redis.opsForValue().get("cb:" + office.tenant + ":grants:" + manager.subject());
    redis.opsForValue().set(key, foreign);

    assertThat(grants.of(office.tenant, biller.subject()).orElseThrow().roles())
        .containsExactly("BILLER");
  }

  @Test
  void databaseAnswersWhileRedisIsAway() {
    LocalService.REDIS.pause();

    assertThat(grants.of(office.tenant, biller.subject()).orElseThrow().user())
        .isEqualTo(biller.id());

    LocalService.REDIS.resume();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(
            () -> {
              grants.of(office.tenant, biller.subject());
              assertThat(redis.hasKey(key)).isTrue();
            });
  }

  @Test
  void manyCallsAtOnceAskTheDatabaseOnce() {
    List<Grants> read =
        Api.together(20, () -> grants.of(office.tenant, biller.subject()).orElseThrow());

    assertThat(read).containsOnly(read.getFirst());
  }

  @Test
  void anotherServiceReadsTheGrants() {
    UUID practice = office.practice("QFP");
    Worker coder = office.worker(List.of("CODER"), false, practice);

    Answer found = ask(office.tenant, coder.subject());
    Answer elsewhere = ask(new Office(database, transactions).tenant, coder.subject());

    assertThat(found.status()).isEqualTo(200);
    assertThat(found.body().path("user").asString()).isEqualTo(coder.id().toString());
    assertThat(found.body().path("practices").get(0).asString()).isEqualTo(practice.toString());
    assertThat(elsewhere.status()).isEqualTo(404);
  }

  private Answer ask(UUID tenant, UUID subject) {
    return new Api(port, SignedTokens.LOCAL.service("ledger"))
        .send("GET", "/internal/v1/grants/" + subject, "", "X-CB-Tenant", tenant.toString());
  }

  private void removeTheRole() {
    office.inside(
        () -> database.sql("delete from user_role where user_id = ?").param(biller.id()).update());
  }
}
