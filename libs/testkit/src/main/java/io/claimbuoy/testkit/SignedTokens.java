package io.claimbuoy.testkit;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class SignedTokens {

  public static final SignedTokens LOCAL = new SignedTokens();

  private static final String GRANTS = "/internal/v1/grants/";
  private static final JsonMapper JSON = JsonMapper.shared();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

  private final Map<String, Map<String, Object>> grants = new ConcurrentHashMap<>();
  private final Map<String, KeyPair> published = new HashMap<>();
  private final String address;
  private final String first;
  private String current;
  private volatile boolean away;

  private final Map<String, Map<String, Object>> questions = new ConcurrentHashMap<>();

  private SignedTokens() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      address = "http://127.0.0.1:" + server.getAddress().getPort();
      rotateKey();
      first = current;
      server.createContext(
          "/keys",
          exchange -> {
            byte[] keys = JSON.writeValueAsBytes(Map.of("keys", publicKeys()));
            exchange.sendResponseHeaders(away ? 503 : 200, away ? -1 : keys.length);
            try (exchange) {
              if (!away) {
                exchange.getResponseBody().write(keys);
              }
            }
          });
      server.createContext(
          "/realms/claimbuoy/protocol/openid-connect/token",
          exchange ->
              answer(exchange, 200, Map.of("access_token", service("edi"), "expires_in", 300)));
      server.createContext(
          GRANTS,
          exchange -> {
            Map<String, Object> known =
                grants.get(exchange.getRequestURI().getPath().substring(GRANTS.length()));
            answer(exchange, known == null ? 404 : 200, known == null ? Map.of() : known);
          });
      HttpHandler asked =
          exchange -> {
            Map<String, Object> known = questions.get(exchange.getRequestURI().getPath());
            answer(exchange, known == null ? 404 : 200, known == null ? Map.of() : known);
          };
      server.createContext("/internal/v1/eligibility-checks/", asked);
      server.createContext("/internal/v1/prior-auths/", asked);
      server.createContext("/internal/v1/status-inquiries/", asked);
      server.createContext(
          "/internal/v1/submissions/content",
          exchange -> {
            JsonNode wanted = JSON.readTree(exchange.getRequestBody());
            Map<String, Object> known =
                questions.get(
                    batch(wanted.path("batchId").asString(), wanted.path("after").asString("")));
            answer(exchange, known == null ? 404 : 200, known == null ? Map.of() : known);
          });
      server.start();
    } catch (IOException refused) {
      throw new UncheckedIOException(refused);
    }
  }

  public void question(UUID check, Map<String, Object> question) {
    questions.put("/internal/v1/eligibility-checks/" + check + "/question", question);
  }

  public void authorization(UUID request, Map<String, Object> question) {
    questions.put("/internal/v1/prior-auths/" + request + "/question", question);
  }

  public void claimStatus(UUID inquiry, Map<String, Object> question) {
    questions.put("/internal/v1/status-inquiries/" + inquiry + "/question", question);
  }

  public void submissions(UUID batch, UUID after, Map<String, Object> contents) {
    questions.put(batch(batch.toString(), Objects.toString(after, "")), contents);
  }

  private static String batch(String batch, String after) {
    return "/internal/v1/submissions/content/" + batch + "/" + after;
  }

  Map<String, String> settings() {
    return Map.of("SIGN_IN_ISSUER", issuer(), "SIGN_IN_KEYS", address + "/keys");
  }

  public Map<String, String> grantsSettings() {
    return Map.of("BILLING_ADDRESS", address.replace("http://", ""), "KEYCLOAK_ADDRESS", address);
  }

  private static void answer(HttpExchange exchange, int status, Map<String, Object> content)
      throws IOException {
    byte[] body = JSON.writeValueAsBytes(content);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    try (exchange) {
      exchange.getResponseBody().write(body);
    }
  }

  public String issuer() {
    return address + "/realms/claimbuoy";
  }

  public void keysAreAway(boolean gone) {
    away = gone;
  }

  public synchronized void rotateKey() {
    current = UUID.randomUUID().toString();
    published.put(current, newKey());
  }

  public synchronized void useFirstKey() {
    current = first;
  }

  public String person(UUID tenant, UUID subject, String... roles) {
    return person(tenant, subject, true, roles);
  }

  public String person(UUID tenant, UUID subject, boolean allPractices, String... roles) {
    grants.put(
        subject.toString(),
        Map.of(
            "user",
            subject,
            "roles",
            List.of(roles),
            "allPractices",
            allPractices,
            "practices",
            List.of()));
    return token(
        Map.of(
            "sub", subject.toString(),
            "tenant_id", tenant.toString(),
            "roles", List.of(roles)));
  }

  public String platformAdmin() {
    return token(Map.of("roles", List.of("PLATFORM_ADMIN")));
  }

  public String service(String name) {
    return token(Map.of("aud", "cb-internal", "azp", "claimbuoy-" + name));
  }

  public String token(Map<String, Object> changes) {
    return sign(currentKey(), claims(changes));
  }

  public String unsigned(Map<String, Object> changes) {
    return part(Map.of("alg", "none", "typ", "JWT")) + "." + part(claims(changes)) + ".";
  }

  public String signedByAStranger(Map<String, Object> changes) {
    return sign(Map.entry(currentKey().getKey(), newKey()), claims(changes));
  }

  private synchronized Map.Entry<String, KeyPair> currentKey() {
    return Map.entry(current, published.get(current));
  }

  private Map<String, Object> claims(Map<String, Object> changes) {
    long now = Instant.now().getEpochSecond();
    Map<String, Object> claims = new HashMap<>();
    claims.put("iss", issuer());
    claims.put("aud", "cb-api");
    claims.put("azp", "claimbuoy-edge");
    claims.put("name", "Test Person");
    claims.put("sub", UUID.randomUUID().toString());
    claims.put("iat", now);
    claims.put("auth_time", now);
    claims.put("exp", now + 3600);
    claims.putAll(changes);
    return claims;
  }

  private synchronized List<Map<String, String>> publicKeys() {
    return published.entrySet().stream()
        .map(
            key -> {
              RSAPublicKey open = (RSAPublicKey) key.getValue().getPublic();
              return Map.of(
                  "kty",
                  "RSA",
                  "use",
                  "sig",
                  "alg",
                  "RS256",
                  "kid",
                  key.getKey(),
                  "n",
                  number(open.getModulus()),
                  "e",
                  number(open.getPublicExponent()));
            })
        .toList();
  }

  private static KeyPair newKey() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(3072);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static String sign(Map.Entry<String, KeyPair> key, Map<String, Object> claims) {
    try {
      String content =
          part(Map.of("alg", "RS256", "typ", "JWT", "kid", key.getKey())) + "." + part(claims);
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(key.getValue().getPrivate());
      signature.update(content.getBytes(StandardCharsets.US_ASCII));
      return content + "." + BASE64.encodeToString(signature.sign());
    } catch (GeneralSecurityException missing) {
      throw new IllegalStateException(missing);
    }
  }

  private static String part(Map<String, Object> content) {
    return BASE64.encodeToString(JSON.writeValueAsBytes(content));
  }

  private static String number(BigInteger value) {
    byte[] bytes = value.toByteArray();
    return BASE64.encodeToString(Arrays.copyOfRange(bytes, bytes[0] == 0 ? 1 : 0, bytes.length));
  }
}
