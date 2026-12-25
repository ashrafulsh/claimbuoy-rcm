package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.edge.Billing.SessionEvent;
import io.claimbuoy.edge.Browser.Page;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SessionEventsIT extends EdgeTest {

  private static final String ME = "/api/billing/v1/me";

  @Autowired private RedisConnectionFactory connections;

  @BeforeEach
  void forgetOlderEvents() {
    redis.delete("edge:sign-outs").block(Duration.ofSeconds(5));
    Billing.SESSION_EVENTS.clear();
  }

  @AfterEach
  void takeEventsAgain() {
    Billing.SESSION_EVENT_ANSWER.set(204);
    redis.delete("edge:sign-outs").block(Duration.ofSeconds(5));
  }

  @Test
  void aSignInIsToldBeforeTheSessionIsUsable() {
    Browser browser = signedIn();

    JsonNode me = claims(browser.get(ME).json().path("Authorization").path(0).asString());
    assertThat(Billing.SESSION_EVENTS).hasSize(1);
    SessionEvent told = Billing.SESSION_EVENTS.getFirst();
    assertThat(told.kind()).isEqualTo("SIGNED_IN");
    assertThat(told.subject()).isEqualTo(me.path("sub").asString());
    assertThat(told.tenant()).isEqualTo(me.path("tenant_id").asString());
    assertThat(told.address()).isEqualTo("127.0.0.1");
  }

  @Test
  void theCallToBillingUsesATokenThatIsOnlyForServices() {
    Browser browser = signedIn();

    JsonNode gate = claims(Billing.SESSION_EVENTS.getFirst().token());
    assertThat(gate.path("azp").asString()).isEqualTo("claimbuoy-gate");
    assertThat(gate.path("aud").toString()).isEqualTo("\"cb-internal\"");
    assertThat(
            claims(browser.get(ME).json().path("Authorization").path(0).asString())
                .path("aud")
                .toString())
        .doesNotContain("cb-internal");
  }

  @Test
  void aSignInThatCannotBeRecordedGivesNoSession() {
    Billing.SESSION_EVENT_ANSWER.set(503);
    Browser browser = new Browser();
    Page callback = browser.enter(browser.openForm("/auth/login"), person(), PASSWORD);
    List<String> before = sessions();

    Page answer = browser.follow(callback);

    assertThat(answer.header("Location")).isEqualTo("/signin?reason=unavailable");
    assertThat(browser.get(ME).status()).isEqualTo(401);
    assertThat(sessions()).hasSizeLessThan(before.size());
  }

  @Test
  void aLoginThatCannotBeRememberedGivesNoSession() {
    Browser browser = new Browser();
    Page callback = browser.enter(browser.openForm("/auth/login"), person(), PASSWORD);
    List<String> before = sessions();

    Page answer;
    rights("-set");
    try {
      answer = browser.follow(callback);
    } finally {
      rights("+set");
    }

    assertThat(answer.header("Location")).isEqualTo("/signin?reason=sessions");
    assertThat(browser.get(ME).status()).isEqualTo(401);
    assertThat(sessions()).hasSizeLessThan(before.size());
  }

  @Test
  void aSignOutThatCannotBeReadHoldsUpNoOther() {
    redis.opsForList().rightPush("edge:sign-outs", "nonsense").block(Duration.ofSeconds(5));

    signedIn().write("POST", "/auth/logout", "");

    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(Billing.SESSION_EVENTS)
                    .extracting(SessionEvent::kind)
                    .containsExactly("SIGNED_IN", "SIGNED_OUT"));
  }

  private void rights(String change) {
    try (RedisConnection connection = connections.getConnection()) {
      connection.execute(
          "ACL",
          Stream.of("SETUSER", "default", change)
              .map(part -> part.getBytes(StandardCharsets.UTF_8))
              .toArray(byte[][]::new));
    }
  }

  @Test
  void aSignOutIsToldOnceAndAgainUntilItIsTaken() {
    Browser browser = signedIn();
    Billing.SESSION_EVENT_ANSWER.set(503);

    assertThat(browser.write("POST", "/auth/logout", "").status()).isEqualTo(204);
    await()
        .during(Duration.ofSeconds(3))
        .atMost(Duration.ofSeconds(5))
        .until(() -> waitingSignOuts() == 1);
    Billing.SESSION_EVENT_ANSWER.set(204);

    await().atMost(Duration.ofSeconds(10)).until(() -> waitingSignOuts() == 0);
    assertThat(Billing.SESSION_EVENTS)
        .extracting(SessionEvent::kind)
        .containsExactly("SIGNED_IN", "SIGNED_OUT");
    SessionEvent out = Billing.SESSION_EVENTS.getLast();
    assertThat(out.address()).isEqualTo("127.0.0.1");
    assertThat(out.subject()).isEqualTo(Billing.SESSION_EVENTS.getFirst().subject());
    assertThat(out.tenant()).isEqualTo(Billing.SESSION_EVENTS.getFirst().tenant());
  }

  @Test
  void theEndOfALoginInKeycloakIsToldWithoutAnAddress() {
    String username = person();
    new Browser().signIn(username, PASSWORD);

    keycloak.signOut(username);

    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(() -> assertThat(Billing.SESSION_EVENTS).hasSize(2));
    assertThat(Billing.SESSION_EVENTS.getLast().kind()).isEqualTo("SIGNED_OUT");
    assertThat(Billing.SESSION_EVENTS.getLast().address()).isNull();
  }

  private long waitingSignOuts() {
    return redis.opsForList().size("edge:sign-outs").block(Duration.ofSeconds(5));
  }

  private static JsonNode claims(String bearer) {
    return JsonMapper.shared()
        .readTree(Base64.getUrlDecoder().decode(bearer.replace("Bearer ", "").split("\\.")[1]));
  }
}
