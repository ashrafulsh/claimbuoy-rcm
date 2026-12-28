package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edge.Browser.Page;
import io.claimbuoy.testkit.LocalService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ProtectionIT extends EdgeTest {

  private static final String CHECKS = "/api/billing/v1/system-checks";

  @AfterEach
  void bringRedisBack() {
    LocalService.REDIS.resume();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/api/billing/v1/me", "/elsewhere", "/logout/x"})
  void everyAnswerCarriesTheProtectingHeaders(String path) {
    Page page = new Browser().get(path);

    assertThat(page.header("Content-Security-Policy"))
        .contains("default-src 'self'", "frame-ancestors 'none'", "object-src 'none'");
    assertThat(page.header("Strict-Transport-Security")).contains("max-age=31536000");
    assertThat(page.header("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(page.header("Referrer-Policy")).isEqualTo("no-referrer");
    assertThat(page.header("X-Frame-Options")).isEqualTo("DENY");
  }

  @Test
  void onePersonCannotFloodTheServices() {
    Browser busy = signedIn();
    Browser other = signedIn();

    List<Page> answers =
        IntStream.range(0, 120).parallel().mapToObj(call -> busy.get(CHECKS)).toList();

    assertThat(answers).extracting(Page::status).contains(201, 429).containsOnly(201, 429);
    Page refused = answers.stream().filter(page -> page.status() == 429).findFirst().orElseThrow();
    assertThat(refused.header("Retry-After")).isEqualTo("1");
    assertThat(refused.problem()).isEqualTo("too-many-requests");
    assertThat(other.get(CHECKS).status()).isEqualTo(201);
  }

  @Test
  void anAddressStartsTenLoginsAMinute() {
    List<String> opened =
        IntStream.range(0, 12)
            .mapToObj(login -> new Browser().get("/auth/login").header("Location"))
            .toList();

    assertThat(opened.subList(0, 10)).allMatch(page -> page.contains("/realms/claimbuoy/"));
    assertThat(opened.getLast()).isEqualTo("/signin?reason=limited");
  }

  @Test
  void aBodyIsLimited() {
    Browser browser = signedIn();
    String csrf = browser.csrf();

    Page large = browser.write("POST", CHECKS, "x".repeat(1024 * 1024 + 1), Browser.HOME, csrf);
    Page endless =
        browser.send(
            "POST",
            URI.create(Browser.HOME + CHECKS),
            BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[10])),
            "Origin",
            Browser.HOME,
            "X-CB-CSRF",
            csrf);

    assertThat(large.status()).isEqualTo(413);
    assertThat(large.problem()).isEqualTo("body-too-large");
    assertThat(endless.status()).isEqualTo(411);
    assertThat(endless.problem()).isEqualTo("length-missing");
  }

  @ParameterizedTest
  @ValueSource(strings = {Billing.SLOW_LIST, Billing.SLOW_FEES, Billing.SLOW_EXCHANGE})
  void aFileMayBeLargeAndTakeItsTime(String path) {
    Browser browser = signedIn();

    Page loaded = browser.write("POST", path, "x".repeat(3 * 1024 * 1024));

    assertThat(loaded.status()).isEqualTo(200);
    assertThat(loaded.response().body()).isEqualTo("3145728 bytes");
  }

  @ParameterizedTest
  @CsvSource({
    Billing.SLOW_LIST + ", 200",
    Billing.SLOW_FEES + ", 200",
    Billing.SLOW_EXCHANGE + ", 50"
  })
  void aFileIsLimitedToo(String path, long megabytes) throws IOException {
    Browser browser = signedIn();
    String request =
        "POST %s HTTP/1.1\r\nHost: localhost:%d\r\nOrigin: %s\r\nX-CB-CSRF: %s\r\nCookie: %s=%s\r\nContent-Length: %d\r\nConnection: close\r\n\r\n"
            .formatted(
                path,
                LocalService.edgePort(),
                Browser.HOME,
                browser.csrf(),
                Browser.SESSION,
                browser.session(),
                megabytes * 1024 * 1024 + 1);

    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), LocalService.edgePort())) {
      socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));

      assertThat(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
          .startsWith("HTTP/1.1 413");
    }
  }

  @Test
  void anotherHostNameFindsNothing() throws IOException {
    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), LocalService.edgePort())) {
      socket
          .getOutputStream()
          .write(
              "GET / HTTP/1.1\r\nHost: example.test\r\nConnection: close\r\n\r\n"
                  .getBytes(StandardCharsets.US_ASCII));

      assertThat(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
          .startsWith("HTTP/1.1 404")
          .contains("urn:claimbuoy:problem:not-found");
    }
  }

  @Test
  void nobodyGetsInWhileTheSessionsCannotBeRead() {
    Browser browser = signedIn();
    LocalService.REDIS.pause();

    Page refused = browser.get("/api/billing/v1/me");
    Page login = new Browser().get("/auth/login");
    Page start = new Browser().get("/");

    assertThat(refused.status()).isEqualTo(503);
    assertThat(refused.problem()).isEqualTo("sessions-unavailable");
    assertThat(login.header("Location")).isEqualTo("/signin?reason=sessions");
    assertThat(start.status()).isEqualTo(200);
  }
}
