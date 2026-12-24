package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
class KeyRotationIT {

  private static final String ME = "/api/billing/v1/me";
  private static final SignedTokens TOKENS = SignedTokens.LOCAL;

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Worker biller;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    biller = office.with("BILLER");
  }

  @AfterEach
  void bringTheKeysBack() {
    TOKENS.keysAreAway(false);
    TOKENS.useFirstKey();
  }

  @Test
  void tokenOfRotatedKeyWorksUntilExpiry() {
    assertThat(me(biller.token()).status()).isEqualTo(200);

    TOKENS.rotateKey();
    String fresh = TOKENS.person(office.tenant, biller.subject(), "BILLER");

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(me(fresh).status()).isEqualTo(200));
    assertThat(me(biller.token()).status()).isEqualTo(200);
    assertThat(me(endedSecondsAgo(60)).status()).isEqualTo(401);
  }

  @Test
  void clockDifferenceOfHalfAMinuteIsAccepted() {
    assertThat(me(endedSecondsAgo(20)).status()).isEqualTo(200);
  }

  @Test
  void knownKeysOutliveAnOutageAndUnknownOnesSayWhy() {
    assertThat(me(biller.token()).status()).isEqualTo(200);
    TOKENS.keysAreAway(true);
    assertThat(me(biller.token()).status()).isEqualTo(200);

    TOKENS.rotateKey();
    Answer unknown = me(TOKENS.person(office.tenant, biller.subject(), "BILLER"));

    assertThat(unknown.status()).isIn(401, 503);
    assertThat(me(biller.token()).status()).isEqualTo(200);
  }

  @Test
  void editedTenantBreaksTheSignature() {
    Office other = new Office(database, transactions);
    String[] ours = biller.token().split("\\.");
    String[] theirs = TOKENS.person(other.tenant, biller.subject(), "BILLER").split("\\.");

    assertThat(me(ours[0] + "." + theirs[1] + "." + ours[2]).status()).isEqualTo(401);
  }

  @Test
  void personIsNotKnownInAnotherTenant() {
    Office other = new Office(database, transactions);

    Answer answer = me(TOKENS.person(other.tenant, biller.subject(), "BILLER"));

    assertThat(answer.status()).isEqualTo(403);
    assertThat(answer.problem()).isEqualTo("no-access");
  }

  @Test
  void statementInTheTenantClaimIsRefused() {
    Answer answer =
        me(
            TOKENS.token(
                Map.of(
                    "sub", biller.subject().toString(),
                    "roles", List.of("BILLER"),
                    "tenant_id", office.tenant + "' or '1'='1")));

    assertThat(answer.status()).isEqualTo(401);
  }

  private String endedSecondsAgo(int seconds) {
    long end = Instant.now().getEpochSecond() - seconds;
    return TOKENS.token(
        Map.of(
            "sub", biller.subject().toString(),
            "roles", List.of("BILLER"),
            "tenant_id", office.tenant.toString(),
            "iat", end - 300,
            "exp", end));
  }

  private Answer me(String token) {
    return new Api(port, token).get(ME);
  }
}
