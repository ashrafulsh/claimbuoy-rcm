package io.claimbuoy.edge;

import io.claimbuoy.testkit.KeycloakAdmin;
import io.claimbuoy.testkit.LocalService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    webEnvironment = WebEnvironment.DEFINED_PORT,
    properties = {
      "spring.cloud.gateway.server.webflux.httpclient.response-timeout=1s",
      "claimbuoy.edge.names=localhost,127.0.0.1,host.docker.internal"
    })
@ContextConfiguration(initializers = EdgeServices.class)
abstract class EdgeTest {

  static final String PASSWORD = "quiet-harbour-lantern-7";

  @Autowired ReactiveStringRedisTemplate redis;

  KeycloakAdmin keycloak;

  @DynamicPropertySource
  static void addresses(DynamicPropertyRegistry settings) {
    settings.add("server.port", LocalService::edgePort);
    for (String service : List.of("BILLING", "EDI", "LEDGER", "INSIGHT")) {
      settings.add(service + "_ADDRESS", () -> Billing.ADDRESS);
    }
  }

  @BeforeEach
  void startWithFreshLimits() {
    keycloak = new KeycloakAdmin();
    redis.delete(redis.keys("request_rate_limiter.*")).block(Duration.ofSeconds(5));
  }

  String person() {
    return person(List.of());
  }

  String person(List<Map<String, Object>> moreCredentials) {
    String username = "p." + UUID.randomUUID().toString().substring(0, 8);
    var password = Map.<String, Object>of("type", "password", "value", PASSWORD);
    keycloak.create(
        Map.of(
            "username",
            username,
            "firstName",
            "Person",
            "email",
            username + "@claimbuoy.example",
            "emailVerified",
            true,
            "enabled",
            true,
            "attributes",
            Map.of("tenant_id", List.of(UUID.randomUUID().toString())),
            "credentials",
            Stream.concat(Stream.of(password), moreCredentials.stream()).toList()));
    return username;
  }

  Browser signedIn() {
    Browser browser = new Browser();
    browser.signIn(person(), PASSWORD);
    return browser;
  }

  List<String> sessions() {
    return redis.keys("edge:session:sessions:*").collectList().block(Duration.ofSeconds(5));
  }
}
