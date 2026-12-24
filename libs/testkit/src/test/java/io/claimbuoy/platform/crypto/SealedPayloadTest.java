package io.claimbuoy.platform.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.ServiceToken;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class SealedPayloadTest {

  private static final String TYPE = "PatientChanged";

  private static KeyPair ledger;
  private static KeyPair stranger;

  private final UUID tenant = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID();
  private final DataKey key = new DataKey(3, new SecretKeySpec(new byte[32], "AES"));
  private final SealedPayload billing = new SealedPayload(() -> key, version -> key);
  private final List<String> calls = new ArrayList<>();
  private HttpServer server;
  private Instant now = Instant.parse("2026-01-05T10:00:00Z");

  @BeforeAll
  static void makePairs() throws Exception {
    KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA");
    pairs.initialize(3072);
    ledger = pairs.generateKeyPair();
    stranger = pairs.generateKeyPair();
  }

  @BeforeEach
  void startBilling() throws Exception {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          calls.add(path + " " + exchange.getRequestHeaders().getFirst("X-CB-Tenant"));
          Map<String, Object> answer =
              path.endsWith("/token")
                  ? Map.of("access_token", "a-token", "expires_in", 300)
                  : Map.of("version", 3, "key", KeyWrap.wrap(ledger.getPublic(), tenant, key));
          byte[] body = JsonMapper.shared().writeValueAsBytes(answer);
          boolean known = path.endsWith("/token") || path.endsWith("/3");
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(known ? 200 : 404, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopBilling() {
    server.stop(0);
  }

  @Test
  void aReaderOpensWhatBillingSealedAndAsksForTheKeyOnce() {
    String sealed = billing.seal(TYPE, patient, Map.of("lastName", "Quimby"));
    SealedPayload reader = reader(ledger);

    assertThat(sealed).doesNotContain("Quimby");
    assertThat(new String(Base64.getDecoder().decode(sealed), StandardCharsets.ISO_8859_1))
        .doesNotContain("Quimby");
    for (int number = 0; number < 5; number++) {
      assertThat(open(reader, sealed)).isEqualTo("Quimby");
    }
    assertThat(calls)
        .containsExactlyInAnyOrder(
            "/protocol/openid-connect/token null", "/internal/v1/keys/transit/3 " + tenant);
  }

  @Test
  void aKeyIsForgottenAfterTenMinutes() {
    String sealed = billing.seal(TYPE, patient, Map.of("lastName", "Quimby"));
    SealedPayload reader = reader(ledger);
    open(reader, sealed);
    now = now.plus(Duration.ofMinutes(10));
    open(reader, sealed);

    assertThat(calls).filteredOn(call -> call.contains("/transit/")).hasSize(2);
  }

  @Test
  void aKeyWrappedForAnotherServiceDoesNotOpen() {
    String sealed = billing.seal(TYPE, patient, Map.of("lastName", "Quimby"));

    assertThatThrownBy(() -> open(reader(stranger), sealed))
        .isInstanceOf(UnreadableValue.class)
        .hasMessage("the transit key 3 was wrapped for somebody else");
  }

  @Test
  void aKeyOfAnotherTenantOrVersionDoesNotUnwrap() {
    byte[] wrapped = KeyWrap.wrap(ledger.getPublic(), tenant, key);

    assertThatThrownBy(() -> KeyWrap.unwrap(ledger.getPrivate(), UUID.randomUUID(), 3, wrapped))
        .isInstanceOf(UnreadableValue.class);
    assertThatThrownBy(() -> KeyWrap.unwrap(ledger.getPrivate(), tenant, 4, wrapped))
        .isInstanceOf(UnreadableValue.class);
  }

  @Test
  void aPayloadCopiedToAnotherEventDoesNotOpen() {
    String sealed = billing.seal(TYPE, patient, Map.of("lastName", "Quimby"));

    assertThatThrownBy(() -> billing.open("CoverageChanged", patient, sealed))
        .isInstanceOf(UnreadableValue.class);
    assertThatThrownBy(() -> billing.open(TYPE, UUID.randomUUID(), sealed))
        .isInstanceOf(UnreadableValue.class);
    assertThatThrownBy(() -> billing.open(TYPE, patient, "no payload"))
        .isInstanceOf(UnreadableValue.class);
  }

  @Test
  void anUnknownVersionIsRefused() {
    DataKey later = new DataKey(9, key.secret());
    String sealed =
        new SealedPayload(() -> later, version -> later).seal(TYPE, patient, Map.of("a", "b"));

    assertThatThrownBy(() -> open(reader(ledger), sealed))
        .isInstanceOf(UnreadableValue.class)
        .hasMessage("there is no transit key of version 9");
  }

  @Test
  void aReaderCannotSeal() {
    assertThatThrownBy(() -> reader(ledger).seal(TYPE, patient, Map.of()))
        .hasMessage("only billing seals a payload");
  }

  @Test
  void aShortOrBrokenKeyFileIsNamed() throws Exception {
    KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA");
    pairs.initialize(2048);
    String shortKey = encoded(pairs.generateKeyPair().getPublic().getEncoded());

    assertThatThrownBy(() -> KeyWrap.publicKey("transit_public_key_ledger", shortKey))
        .hasMessageContaining("transit_public_key_ledger");
    assertThatThrownBy(() -> KeyWrap.privateKey("transit_private_key_ledger", "???"))
        .hasMessageContaining("transit_private_key_ledger")
        .hasNoCause();
  }

  private SealedPayload reader(KeyPair own) {
    String address = "http://127.0.0.1:" + server.getAddress().getPort();
    Clock clock =
        new Clock() {
          @Override
          public Instant instant() {
            return now;
          }

          @Override
          public ZoneOffset getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(ZoneId zone) {
            return this;
          }
        };
    TransitKeys keys =
        new TransitKeys(
            RestClient.create(address),
            new ServiceToken(RestClient.builder(), address, "claimbuoy-ledger", "secret", clock),
            KeyWrap.privateKey("own", encoded(own.getPrivate().getEncoded())),
            clock);
    return new SealedPayload(
        () -> {
          throw new IllegalStateException("only billing seals a payload");
        },
        keys::of);
  }

  private String open(SealedPayload reader, String sealed) {
    return TenantContext.<String, RuntimeException>call(
        TenantScope.wholeTenant(tenant),
        () -> reader.open(TYPE, patient, sealed).path("lastName").asString());
  }

  private static String encoded(byte[] bytes) {
    return Base64.getEncoder().encodeToString(bytes);
  }
}
