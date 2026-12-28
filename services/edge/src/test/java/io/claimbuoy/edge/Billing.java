package io.claimbuoy.edge;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class Billing {

  static final String ADDRESS = "127.0.0.1:" + start().getAddress().getPort();

  private static final Pattern KNOWN =
      Pattern.compile(
          "/api/billing/v1/system-checks(?:/[0-9a-f-]+)?"
              + "|/api/billing/v1/(?:code-sets|fee-schedules)/[0-9a-f-]+/file"
              + "|/api/(?:edi|ledger|insight)/v1/platform/dead-letters");

  static final List<SessionEvent> SESSION_EVENTS = new CopyOnWriteArrayList<>();
  static final AtomicInteger SESSION_EVENT_ANSWER = new AtomicInteger(204);

  static final String SLOW_LIST =
      "/api/billing/v1/code-sets/01941f29-7c00-7000-8000-00000000000c/file";
  static final String SLOW_FEES =
      "/api/billing/v1/fee-schedules/01941f29-7c00-7000-8000-00000000000c/file";

  static final String SLOW_EXCHANGE = "/api/edi/v1/files";

  static final String SLOW_COVERAGE =
      "/api/billing/v1/coverages/01941f29-7c00-7000-8000-00000000000c/eligibility-checks";
  static final String SLOW_STATUS =
      "/api/billing/v1/claims/01941f29-7c00-7000-8000-00000000000c/status-inquiries";

  record SessionEvent(String subject, String kind, String tenant, String address, String token) {}

  private Billing() {}

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/", Billing::echo);
      server.createContext("/internal/v1/session-events", Billing::sessionEvent);
      server.createContext(SLOW_LIST, Billing::readsSlowly);
      server.createContext(SLOW_FEES, Billing::readsSlowly);
      server.createContext(SLOW_EXCHANGE, Billing::readsSlowly);
      server.createContext(SLOW_COVERAGE, Billing::readsSlowly);
      server.createContext(SLOW_STATUS, Billing::readsSlowly);
      server.createContext("/api/billing/v1/me", Billing::headers);
      server.createContext("/api/billing/v1/system-checks/hangs-up", HttpExchange::close);
      server.createContext("/api/billing/v1/system-checks/never-answers", exchange -> {});
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new IllegalStateException(noPort);
    }
  }

  private static void readsSlowly(HttpExchange exchange) throws IOException {
    int length = exchange.getRequestBody().readAllBytes().length;
    LockSupport.parkNanos(Duration.ofSeconds(11).toNanos());
    answer(exchange, 200, "text/plain", length + " bytes");
  }

  private static void echo(HttpExchange exchange) throws IOException {
    String request = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
    boolean known = KNOWN.matcher(exchange.getRequestURI().getPath()).matches();
    answer(
        exchange,
        known ? 201 : 404,
        "text/plain",
        exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + request);
  }

  private static void sessionEvent(HttpExchange exchange) throws IOException {
    JsonNode event = JsonMapper.shared().readTree(exchange.getRequestBody().readAllBytes());
    int answer = SESSION_EVENT_ANSWER.get();
    if (answer == 204) {
      SESSION_EVENTS.add(
          new SessionEvent(
              event.path("subject").asString(),
              event.path("kind").asString(),
              exchange.getRequestHeaders().getFirst("X-CB-Tenant"),
              exchange.getRequestHeaders().getFirst("X-CB-Client"),
              exchange.getRequestHeaders().getFirst("Authorization")));
    }
    exchange.sendResponseHeaders(answer, -1);
    exchange.close();
  }

  private static void headers(HttpExchange exchange) throws IOException {
    Map<String, List<String>> received = new TreeMap<>(exchange.getRequestHeaders());
    answer(exchange, 200, "application/json", JsonMapper.shared().writeValueAsString(received));
  }

  private static void answer(HttpExchange exchange, int status, String type, String body)
      throws IOException {
    byte[] bytes = body.getBytes(UTF_8);
    exchange.getResponseHeaders().add("Content-Type", type);
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }
}
