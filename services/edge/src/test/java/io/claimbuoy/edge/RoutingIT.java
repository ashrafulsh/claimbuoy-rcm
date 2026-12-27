package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.RestTestClient;

class RoutingIT extends EdgeTest {

  private RestTestClient client;

  @BeforeEach
  void connect() {
    HttpClient plain = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    Browser browser = signedIn();
    client =
        RestTestClient.bindToServer(new JdkClientHttpRequestFactory(plain))
            .baseUrl(Browser.HOME)
            .defaultHeader("Cookie", Browser.SESSION + "=" + browser.session())
            .defaultHeader("Origin", Browser.HOME)
            .defaultHeader("X-CB-CSRF", browser.csrf())
            .build();
  }

  @Test
  void billingPathReachesBillingUnchanged() {
    client
        .post()
        .uri("/api/billing/v1/system-checks?from=console")
        .contentType(MediaType.APPLICATION_JSON)
        .body("{\"body\":\"hello\"}")
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(String.class)
        .isEqualTo("POST /api/billing/v1/system-checks?from=console {\"body\":\"hello\"}");
  }

  @ParameterizedTest
  @ValueSource(strings = {"edi", "ledger", "insight"})
  void everyServiceWithDeadLettersIsReached(String service) {
    String path = "/api/" + service + "/v1/platform/dead-letters";
    client
        .get()
        .uri(path)
        .exchange()
        .expectStatus()
        .isCreated()
        .expectBody(String.class)
        .value(answer -> assertThat(answer).startsWith("GET " + path));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/billing/v1/system-checks/hangs-up",
        "/api/billing/v1/system-checks/never-answers"
      })
  void silentServiceGivesAProblem(String path) {
    client
        .get()
        .uri(path)
        .exchange()
        .expectStatus()
        .isEqualTo(503)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:claimbuoy:problem:service-unavailable");
  }

  @ParameterizedTest
  @ValueSource(strings = {Billing.SLOW_COVERAGE, Billing.SLOW_STATUS})
  void aQuestionToAPayerMayTakeItsTime(String path) {
    client.post().uri(path).exchange().expectStatus().isOk();
  }

  static Stream<String> pages() throws IOException {
    return Pattern.compile("\\{ path: '(/[^']*)'")
        .matcher(Files.readString(Path.of("../../web/src/App.tsx")))
        .results()
        .map(found -> found.group(1).replaceAll(":\\w+[?]?", "7"))
        .filter(path -> !path.startsWith("/dev/"));
  }

  @ParameterizedTest
  @MethodSource("pages")
  void everyPageOfTheApplicationIsFound(String path) {
    client.get().uri(path).accept(MediaType.TEXT_HTML).exchange().expectStatus().isOk();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/system-check"})
  void pageAddressOpensTheApplicationAndIsCheckedForUpdates(String path) {
    client
        .get()
        .uri(path)
        .accept(MediaType.TEXT_HTML)
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Cache-Control", "no-cache")
        .expectBody(String.class)
        .value(page -> assertThat(page).contains("page under test"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/elsewhere", "/index.html", "/dev/ui", "/claims/019430c2/elsewhere"})
  void anUnknownPageShowsTheApplicationWithTheStatusNotFound(String path) {
    client
        .get()
        .uri(path)
        .accept(MediaType.TEXT_HTML)
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectHeader()
        .valueEquals("Cache-Control", "no-cache")
        .expectBody(String.class)
        .value(page -> assertThat(page).contains("page under test"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/unknown", "/assets/absent.js", "/actuator/unknown"})
  void anUnknownAddressOfAProgramGivesNoPage(String path) {
    client
        .get()
        .uri(path)
        .accept(MediaType.TEXT_HTML, MediaType.ALL)
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectBody(String.class)
        .value(page -> assertThat(page).isNotNull().doesNotContain("page under test"));
  }

  @Test
  void hashedAssetIsKeptByTheBrowser() {
    client
        .get()
        .uri("/assets/app-1a2b.js")
        .exchange()
        .expectStatus()
        .isOk()
        .expectHeader()
        .valueEquals("Cache-Control", "max-age=31536000, public, immutable");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/billing/v1/claims",
        "/api/unknown",
        "/api/billing/v1/system-checks/../../../../actuator/health",
        "/api/billing/v1/system-checks/019430c2/more",
        "/assets/absent.js",
        "/index.html",
        "/elsewhere"
      })
  void unknownAddressIsNotFound(String path) {
    client.get().uri(path).exchange().expectStatus().isNotFound();
  }
}
