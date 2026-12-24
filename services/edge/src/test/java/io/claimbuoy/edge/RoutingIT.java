package io.claimbuoy.edge;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = "spring.cloud.gateway.server.webflux.httpclient.response-timeout=1s")
@ActiveProfiles("slice")
class RoutingIT {

  private static final HttpServer BILLING = billing();

  private RestTestClient client;

  @DynamicPropertySource
  static void pointAtTheStub(DynamicPropertyRegistry settings) {
    settings.add("BILLING_ADDRESS", () -> "127.0.0.1:" + BILLING.getAddress().getPort());
  }

  @BeforeEach
  void connect(@LocalServerPort int port) {
    HttpClient browser =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    client =
        RestTestClient.bindToServer(new JdkClientHttpRequestFactory(browser))
            .baseUrl("http://127.0.0.1:" + port)
            .build();
  }

  @AfterAll
  static void stopTheStub() {
    BILLING.stop(0);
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
  @ValueSource(strings = {"/elsewhere", "/index.html", "/dev/ui", "/claims/019430c2"})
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

  private static HttpServer billing() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/", RoutingIT::echo);
      server.createContext("/api/billing/v1/system-checks/hangs-up", HttpExchange::close);
      server.createContext("/api/billing/v1/system-checks/never-answers", exchange -> {});
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new IllegalStateException(noPort);
    }
  }

  private static void echo(HttpExchange exchange) throws IOException {
    String request = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    byte[] answer =
        (exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + request)
            .getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "text/plain");
    exchange.sendResponseHeaders(201, answer.length);
    exchange.getResponseBody().write(answer);
    exchange.close();
  }
}
