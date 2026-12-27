package io.claimbuoy.billing;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class StubExchange {

  static final StubExchange LOCAL = new StubExchange();

  static final class Line {
    final List<JsonNode> asked = new CopyOnWriteArrayList<>();
    volatile int status = 200;
    volatile Map<String, Object> says = findings("ACTIVE", Map.of("copayCents", 2000));
    volatile CountDownLatch held;
  }

  private final Map<String, Line> lines = new ConcurrentHashMap<>();
  private final Map<String, Map<String, Object>> words = new ConcurrentHashMap<>();
  private final Map<String, List<String>> booked = new ConcurrentHashMap<>();
  private final Set<String> away = ConcurrentHashMap.newKeySet();
  private final HttpServer server;

  private StubExchange() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException noPort) {
      throw new UncheckedIOException(noPort);
    }
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext("/internal/v1/eligibility", this::answer);
    server.createContext("/internal/v1/authorizations", this::answer);
    server.createContext("/internal/v1/status-inquiries", this::answer);
    server.createContext("/internal/v1/void-checks", this::journal);
    server.start();
  }

  String address() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  Line of(String member) {
    return lines.computeIfAbsent(member, unused -> new Line());
  }

  void words(Object check, String member, String... texts) {
    words.put(
        "/internal/v1/eligibility/" + check + "/words",
        Map.of("memberId", member, "texts", List.of(texts)));
  }

  void texts(Object authorization, String... texts) {
    words.put(
        "/internal/v1/authorizations/" + authorization + "/words", Map.of("texts", List.of(texts)));
  }

  static Map<String, Object> findings(String state, Map<String, Object> more) {
    Map<String, Object> findings =
        new HashMap<>(
            Map.of(
                "state",
                state,
                "otherMember",
                false,
                "texts",
                false,
                "refusals",
                List.of(),
                "benefits",
                List.of()));
    findings.putAll(more);
    return findings;
  }

  void booked(UUID encounter, String... kinds) {
    booked.put(encounter.toString(), List.of(kinds));
  }

  void journalIsAwayFor(UUID encounter) {
    away.add(encounter.toString());
  }

  private void journal(HttpExchange call) throws IOException {
    boolean named =
        call.getRequestHeaders().getFirst("Authorization") != null
            && call.getRequestHeaders().getFirst("X-CB-Tenant") != null;
    String encounter =
        JsonMapper.shared()
            .readTree(call.getRequestBody().readAllBytes())
            .path("encounterId")
            .asString();
    List<String> standing = booked.getOrDefault(encounter, List.of());
    int status = !named ? 401 : away.contains(encounter) ? 503 : 200;
    send(call, status, Map.of("allowed", standing.isEmpty(), "standing", standing));
  }

  private void answer(HttpExchange call) throws IOException {
    int status = 200;
    Map<String, Object> said = Map.of();
    if (call.getRequestHeaders().getFirst("Authorization") == null
        || call.getRequestHeaders().getFirst("X-CB-Tenant") == null) {
      status = 401;
    } else if (call.getRequestMethod().equals("GET")) {
      said = words.getOrDefault(call.getRequestURI().getPath(), Map.of());
      status = said.isEmpty() ? 503 : 200;
    } else {
      JsonNode wish = JsonMapper.shared().readTree(call.getRequestBody().readAllBytes());
      Line line = of(wish.path(wish.has("claimId") ? "claimId" : "memberId").asString());
      line.asked.add(wish);
      if (line.held != null) {
        hold(line.held);
      }
      status = line.status;
      said = line.says;
    }
    send(call, status, said);
  }

  private static void send(HttpExchange call, int status, Map<String, Object> said)
      throws IOException {
    byte[] body = JsonMapper.shared().writeValueAsBytes(said);
    call.getResponseHeaders().set("Content-Type", "application/json");
    call.sendResponseHeaders(status, body.length);
    try (call) {
      call.getResponseBody().write(body);
    }
  }

  private static void hold(CountDownLatch held) {
    try {
      if (!held.await(20, TimeUnit.SECONDS)) {
        throw new IllegalStateException("nobody released the call");
      }
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
