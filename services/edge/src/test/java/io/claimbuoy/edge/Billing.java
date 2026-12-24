package io.claimbuoy.edge;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

final class Billing {

  static final String ADDRESS = "127.0.0.1:" + start().getAddress().getPort();

  private static final Pattern KNOWN =
      Pattern.compile(
          "/api/billing/v1/system-checks(?:/[0-9a-f-]+)?"
              + "|/api/(?:edi|ledger|insight)/v1/platform/dead-letters");

  private Billing() {}

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
      server.createContext("/", Billing::echo);
      server.createContext("/api/billing/v1/me", Billing::headers);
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
    boolean known = KNOWN.matcher(exchange.getRequestURI().getPath()).matches();
    answer(
        exchange,
        known ? 201 : 404,
        "text/plain",
        exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + request);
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
