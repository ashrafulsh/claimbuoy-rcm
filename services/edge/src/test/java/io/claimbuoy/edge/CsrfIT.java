package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edge.Browser.Page;
import java.net.URI;
import java.net.http.HttpRequest.BodyPublishers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsrfIT extends EdgeTest {

  private static final String CHECKS = "/api/billing/v1/system-checks";

  @Test
  void writeWithoutTokenIsRefused() {
    Browser browser = signedIn();

    Page without =
        browser.send(
            "POST",
            URI.create(Browser.HOME + CHECKS),
            BodyPublishers.ofString("{}"),
            "Origin",
            Browser.HOME);
    Page foreign = browser.write("POST", CHECKS, "{}", Browser.HOME, signedIn().csrf());
    Page right = browser.write("POST", CHECKS, "{}");

    assertThat(without.status()).isEqualTo(403);
    assertThat(without.problem()).isEqualTo("request-not-ours");
    assertThat(foreign.status()).isEqualTo(403);
    assertThat(right.status()).isEqualTo(201);
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://example.test", "null", "http://localhost", "http://127.0.0.1"})
  void writeFromAnotherPageIsRefused(String origin) {
    Browser browser = signedIn();

    Page answer = browser.write("POST", CHECKS, "{}", origin, browser.csrf());

    assertThat(answer.status()).isEqualTo(403);
    assertThat(answer.problem()).isEqualTo("request-not-ours");
  }

  @Test
  void writeWithoutAnOriginIsRefused() {
    Browser browser = signedIn();

    Page answer =
        browser.send(
            "DELETE",
            URI.create(Browser.HOME + CHECKS),
            BodyPublishers.noBody(),
            "X-CB-CSRF",
            browser.csrf());

    assertThat(answer.status()).isEqualTo(403);
  }

  @Test
  void logoutNeedsTheTokenToo() {
    Browser browser = signedIn();

    assertThat(browser.write("POST", "/auth/logout", "", Browser.HOME, "").status()).isEqualTo(403);
    assertThat(browser.get("/auth/logout").status()).isNotEqualTo(204);
    assertThat(browser.get("/auth/session").status()).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/elsewhere", "/logout", "/logout/elsewhere"})
  void addressesOutsideTheApiAcceptNoWriteEither(String path) {
    Page answer = signedIn().fillAt(path, "a=b");

    assertThat(answer.status()).isEqualTo(403);
    assertThat(answer.problem()).isEqualTo("request-not-ours");
  }

  @Test
  void addressOfTheSignInServiceEndsNoSession() {
    Browser browser = signedIn();

    browser.fillAt("/logout", "");

    assertThat(browser.get("/auth/session").status()).isEqualTo(200);
  }

  @Test
  void nobodyGetsATokenWithoutASignIn() {
    Page answer = new Browser().get("/auth/session");

    assertThat(answer.status()).isEqualTo(401);
    assertThat(answer.problem()).isEqualTo("sign-in-required");
  }
}
