package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.edge.Browser.Page;
import io.claimbuoy.testkit.LocalService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SessionIT extends EdgeTest {

  private static final String ME = "/api/billing/v1/me";
  private static final String CODE_SECRET = "a-secret-for-the-codes";

  @AfterEach
  void putKeycloakBack() {
    LocalService.IDENTITY.resume();
    await()
        .ignoreExceptions()
        .atMost(Duration.ofSeconds(20))
        .until(
            () -> {
              keycloak.tokensLast(Duration.ofMinutes(5));
              return true;
            });
  }

  @Test
  void idChangesAtLogin() {
    Browser browser = new Browser();
    Page form = browser.openForm("/auth/login?return=/admin/users");
    String before = browser.session();

    Page callback = browser.enter(form, person(), PASSWORD);
    Page signedIn = browser.follow(callback);

    assertThat(signedIn.status()).isEqualTo(302);
    assertThat(signedIn.header("Location")).isEqualTo("/admin/users");
    assertThat(before).isNotBlank();
    assertThat(browser.session()).isNotBlank().isNotEqualTo(before);
    assertThat(cookieLine(signedIn))
        .containsIgnoringCase("HttpOnly")
        .contains("Secure", "SameSite=Lax", "Path=/")
        .doesNotContain("Domain");
    String after = browser.session();
    browser.cookies.get(Browser.HOME).put(Browser.SESSION, before);
    assertThat(browser.get(ME).status()).isEqualTo(401);
    browser.cookies.get(Browser.HOME).put(Browser.SESSION, after);
    assertThat(browser.get(ME).status()).isEqualTo(200);
  }

  @Test
  void theServiceGetsTheTokenAndNothingOfTheSession() {
    Page answer =
        signedIn()
            .get(ME, "X-CB-Tenant", "elsewhere", "X-CB-CSRF", "x", "X-CB-Client", "203.0.113.9");

    assertThat(claims(answer).path("aud").toString()).contains("cb-api");
    assertThat(claims(answer).path("auth_time").asLong()).isPositive();
    assertThat(answer.response().body())
        .doesNotContainIgnoringCase("cookie")
        .doesNotContainIgnoringCase("x-cb-tenant")
        .doesNotContainIgnoringCase("x-cb-csrf")
        .doesNotContain("203.0.113.9");
    assertThat(answer.json().path("X-cb-client").path(0).asString()).isEqualTo("127.0.0.1");
  }

  @Test
  void aTokenOfTheCallerIsNotUsed() {
    assertThat(new Browser().get(ME, "Authorization", "Bearer made.up.token").status())
        .isEqualTo(401);
    assertThat(signedIn().get(ME, "Authorization", "Bearer made.up.token").response().body())
        .doesNotContain("made.up.token");
  }

  @Test
  void aPersonWithASensitiveRoleNeedsACode() {
    String username =
        person(
            List.of(
                Map.of(
                    "type",
                    "otp",
                    "secretData",
                    "{\"value\":\"" + CODE_SECRET + "\"}",
                    "credentialData",
                    "{\"subType\":\"totp\",\"digits\":6,\"period\":30,"
                        + "\"algorithm\":\"HmacSHA1\"}")));
    keycloak.give(username, "POSTER");
    Browser browser = new Browser();

    Page second = browser.enter(browser.openForm("/auth/login"), username, PASSWORD);

    assertThat(second.status()).isEqualTo(200);
    assertThat(second.response().body()).contains("name=\"otp\"");
    Page wrong = browser.fill(second, Map.of("otp", "000000"));
    assertThat(wrong.status()).isEqualTo(200);
    Page signedIn = browser.follow(browser.fill(wrong, Map.of("otp", code())));
    assertThat(signedIn.header("Location")).isEqualTo("/");
    assertThat(claims(browser.get(ME)).path("roles").toString()).contains("POSTER");
  }

  @Test
  void aPasswordAloneGivesNoTokenPastTheSignInPage() {
    assertThat(keycloak.statusOfAPasswordLogin(person(), PASSWORD)).isIn(400, 401);
  }

  @Test
  void aSensitiveRoleWithoutACodeYetHasToSetOneUp() {
    String username = person();
    keycloak.give(username, "TENANT_ADMIN");
    Browser browser = new Browser();

    Page next = browser.enter(browser.openForm("/auth/login"), username, PASSWORD);

    assertThat(next.header("Location")).doesNotStartWith(Browser.HOME);
    assertThat(browser.get(ME).status()).isEqualTo(401);
  }

  @Test
  void logoutEndsTheSessionHereAndInKeycloak() {
    Browser browser = signedIn();
    String session = browser.session();
    assertThat(browser.write("POST", "/auth/logout", "").status()).isEqualTo(204);

    browser.cookies.get(Browser.HOME).put(Browser.SESSION, session);

    assertThat(browser.get(ME).status()).isEqualTo(401);
    assertThat(sessions()).noneMatch(key -> key.endsWith(session));
    assertThat(browser.openForm("/auth/login").response().body()).contains("name=\"password\"");
  }

  @Test
  void anotherSignInAsksForThePasswordAgain() {
    Browser browser = signedIn();

    assertThat(browser.openForm("/auth/login").response().body()).contains("name=\"password\"");
  }

  @Test
  void endOfTheLoginInKeycloakEndsTheSessionHere() {
    String username = person();
    Browser browser = new Browser();
    browser.signIn(username, PASSWORD);
    assertThat(browser.get(ME).status()).isEqualTo(200);

    keycloak.signOut(username);

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(browser.get(ME).status()).isEqualTo(401));
  }

  @Test
  void aCallThatOnlyLooksLikeKeycloakEndsNothing() {
    Browser browser = signedIn();

    Page answer =
        new Browser().fillAt("/logout/connect/back-channel/keycloak", "logout_token=e30.e30.e30");

    assertThat(answer.status()).isEqualTo(400);
    assertThat(browser.get(ME).status()).isEqualTo(200);
    assertThat(new Browser().get("/logout/elsewhere").status()).isEqualTo(401);
  }

  @Test
  void theTokenIsRenewedWhileKeycloakIsThere() {
    keycloak.tokensLast(Duration.ofSeconds(30));
    Browser browser = signedIn();
    String first = claims(browser.get(ME)).path("jti").asString();

    assertThat(claims(browser.get(ME)).path("jti").asString()).isNotBlank().isNotEqualTo(first);
  }

  @Test
  void signedInPeopleWorkUntilTheTokenEndsWhenKeycloakIsAway() {
    keycloak.tokensLast(Duration.ofSeconds(12));
    Browser browser = signedIn();
    LocalService.IDENTITY.pause();

    assertThat(browser.get(ME).status()).isEqualTo(200);
    await()
        .atMost(Duration.ofSeconds(25))
        .untilAsserted(() -> assertThat(browser.get(ME).status()).isEqualTo(503));
    assertThat(browser.get(ME).problem()).isEqualTo("sign-in-unavailable");

    LocalService.IDENTITY.resume();
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(() -> assertThat(browser.get(ME).status()).isEqualTo(200));
  }

  @Test
  void loginAndLogoutAnswerWhenKeycloakIsAway() {
    Browser browser = signedIn();
    String csrf = browser.csrf();
    LocalService.IDENTITY.pause();

    assertThat(browser.write("POST", "/auth/logout", "", Browser.HOME, csrf).status())
        .isEqualTo(204);
    assertThat(browser.get("/auth/login").header("Location"))
        .isEqualTo("/signin?reason=unavailable");
  }

  @Test
  @Timeout(30)
  void aLoginEndsWithAReasonWhenKeycloakGoesAwayInTheMiddle() {
    Browser browser = new Browser();
    Page callback = browser.enter(browser.openForm("/auth/login"), person(), PASSWORD);
    LocalService.IDENTITY.pause();

    assertThat(browser.follow(callback).header("Location")).isEqualTo("/signin?reason=unavailable");
  }

  @Test
  void aLoginStartedInAnotherBrowserIsNotFinishedHere() {
    Browser attacker = new Browser();
    Page callback = attacker.enter(attacker.openForm("/auth/login"), person(), PASSWORD);
    Browser victim = new Browser();

    Page answer = victim.follow(callback);

    assertThat(answer.header("Location")).isEqualTo("/signin?reason=failed");
    assertThat(victim.get(ME).status()).isEqualTo(401);
  }

  @ParameterizedTest
  @CsvSource(
      quoteCharacter = '"',
      value = {
        "/admin/users%3Fpage%3D2, /admin/users?page=2",
        "https://example.test/, /",
        "//example.test/, /",
        "/%5Cexample.test, /",
        "/%09/example.test, /",
        "/signin, /",
        "/auth/login, /",
        "javascript:alert(1), /"
      })
  void onlyOurPagesFollowALogin(String wanted, String opened) {
    Browser browser = new Browser();
    Page form = browser.openForm("/auth/login?return=" + wanted);

    Page signedIn = browser.follow(browser.enter(form, person(), PASSWORD));

    assertThat(signedIn.header("Location")).isEqualTo(opened);
  }

  @Test
  void aSessionThatCannotBeReadIsNoSession() {
    Browser browser = signedIn();
    String key = "edge:session:sessions:" + browser.session();
    redis.opsForHash().remove(key, "creationTime").block(Duration.ofSeconds(5));
    assertThat(browser.get(ME).status()).isEqualTo(401);

    Browser other = signedIn();
    redis
        .opsForHash()
        .put(
            "edge:session:sessions:" + other.session(),
            "sessionAttr:SPRING_SECURITY_CONTEXT",
            "{\"@class\":\"com.example.Unknown\"}")
        .block(Duration.ofSeconds(5));
    assertThat(other.get(ME).status()).isEqualTo(401);
  }

  @Test
  void theSessionsHoldNoSerializedJava() {
    Browser browser = signedIn();

    var held =
        redis
            .opsForHash()
            .entries("edge:session:sessions:" + browser.session())
            .collectMap(Map.Entry::getKey, entry -> entry.getValue().toString())
            .block(Duration.ofSeconds(5));

    assertThat(held)
        .isNotEmpty()
        .allSatisfy((part, value) -> assertThat(value).doesNotContain("\uFFFD"));
  }

  private static String cookieLine(Page page) {
    return page.response().headers().allValues("Set-Cookie").stream()
        .filter(line -> line.startsWith(Browser.SESSION + "="))
        .reduce((first, last) -> last)
        .orElseThrow();
  }

  private static JsonNode claims(Page me) {
    String token = me.json().path("Authorization").path(0).asString().replace("Bearer ", "");
    return JsonMapper.shared().readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
  }

  private static String code() {
    try {
      Mac mac = Mac.getInstance("HmacSHA1");
      mac.init(new SecretKeySpec(CODE_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
      byte[] sum =
          mac.doFinal(ByteBuffer.allocate(8).putLong(System.currentTimeMillis() / 30_000).array());
      int number = ByteBuffer.wrap(sum).getInt(sum[sum.length - 1] & 0xf) & Integer.MAX_VALUE;
      return "%06d".formatted(number % 1_000_000);
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
