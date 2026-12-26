package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.claimbuoy.edi.application.ExchangeSignature;
import io.claimbuoy.testkit.PartnerContract;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

final class StubPartner {

  static final StubPartner LOCAL = new StubPartner();
  static final String SECRET = "a-key-for-the-tests";

  private static final int MANY = 1024 * 1024;
  private static final long HALF_A_SECOND = 500;

  static final class Mailbox {
    final Map<String, byte[]> offers = new ConcurrentHashMap<>();
    final Map<String, String> hashes = new ConcurrentHashMap<>();
    final Map<String, String> names = new ConcurrentHashMap<>();
    final List<String> confirmed = new CopyOnWriteArrayList<>();
    final List<String> calls = new CopyOnWriteArrayList<>();
    final Map<String, byte[]> stored = new ConcurrentHashMap<>();
    final List<String> bodies = new CopyOnWriteArrayList<>();
    final List<Object> receipts = new CopyOnWriteArrayList<>();
    final Set<String> failing = ConcurrentHashMap.newKeySet();
    final Set<String> altered = ConcurrentHashMap.newKeySet();
    volatile boolean endless;
    volatile Consumer<String> atConfirm = id -> {};
    volatile Runnable halfWay = () -> {};
    volatile int cutAfter = -1;
    volatile int refuseWith;
    volatile boolean forgets;
    volatile boolean keepBeforeWaiting = true;
    volatile CountDownLatch heldPut;
    volatile CountDownLatch heldReply;
    volatile String said = "EB*1**ZA~\nMSG*ZZ CALL WOBBLE";
    volatile String reported = "STC*ZZP1:ZZ20*20261225**150";
    volatile String decided = "HCR*A1*ZZA77";
    volatile Function<String, byte[]> fhir = asked -> new byte[0];
    volatile int fhirStatus = 200;

    void offer(String id, byte[] content) {
      hashes.put(id, sha256(content));
      offers.put(id, content);
    }

    long puts() {
      return calls.stream().filter(call -> call.startsWith("PUT")).count();
    }

    void delayTheNextPut(boolean keptFirst) {
      keepBeforeWaiting = keptFirst;
      heldPut = new CountDownLatch(1);
    }
  }

  private final HttpServer server;
  private final Map<String, Mailbox> mailboxes = new ConcurrentHashMap<>();

  private StubPartner() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException noPort) {
      throw new UncheckedIOException(noPort);
    }
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext("/mailbox/", this::handle);
    server.createContext(
        "/elsewhere/",
        exchange -> {
          exchange.getResponseHeaders().set("Location", origin() + "/mailbox/secret/out");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    server.start();
  }

  String origin() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  Mailbox mailbox(String name) {
    return mailboxes.computeIfAbsent(name, ignored -> new Mailbox());
  }

  static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      byte[] body = exchange.getRequestBody().readAllBytes();
      String path = exchange.getRequestURI().toString();
      if (!isSigned(exchange, path, body)) {
        exchange.sendResponseHeaders(401, -1);
        return;
      }
      String[] parts = path.split("/", 4);
      Mailbox mailbox = mailbox(parts[2]);
      String wanted = parts[3];
      mailbox.calls.add(exchange.getRequestMethod() + " " + wanted);
      if (!PartnerContract.has(exchange.getRequestMethod(), "/" + wanted)) {
        exchange.sendResponseHeaders(400, -1);
      } else if (mailbox.refuseWith > 0) {
        exchange.sendResponseHeaders(mailbox.refuseWith, -1);
      } else if (wanted.equals("realtime")) {
        reply(exchange, mailbox, body);
      } else if (wanted.startsWith("fhir/")) {
        byte[] answer = mailbox.fhir.apply(new String(body, UTF_8));
        exchange.getResponseHeaders().set("Content-Type", "application/fhir+json");
        exchange.sendResponseHeaders(mailbox.fhirStatus, answer.length);
        exchange.getResponseBody().write(answer);
      } else if (wanted.equals("out")) {
        if (mailbox.endless) {
          endless(exchange);
        }
        answer(exchange, "Offers", Map.of("files", offers(mailbox)));
      } else if (wanted.endsWith("/confirm")) {
        String id = wanted.split("/")[1];
        mailbox.atConfirm.accept(id);
        mailbox.confirmed.add(id);
        mailbox.offers.remove(id);
        exchange.sendResponseHeaders(204, -1);
      } else if (wanted.startsWith("out/")) {
        String id = wanted.substring(4);
        if (mailbox.failing.contains(id)) {
          exchange.sendResponseHeaders(500, -1);
          return;
        }
        byte[] content = mailbox.offers.get(id);
        content(
            exchange,
            mailbox,
            mailbox.altered.contains(id) ? Arrays.copyOf(content, content.length / 2) : content);
      } else if (wanted.startsWith("in/status?isa=")) {
        standing(exchange, mailbox, wanted.substring("in/status?isa=".length()));
      } else {
        take(exchange, mailbox, body);
      }
    }
  }

  private static void reply(HttpExchange exchange, Mailbox mailbox, byte[] body)
      throws IOException {
    if (mailbox.heldReply != null) {
      await(mailbox.heldReply);
    }
    String asked = new String(body, US_ASCII);
    if (asked.contains("ST*278*")) {
      send(exchange, Desk.authorization(number(asked) + 500, asked, mailbox.decided));
      return;
    }
    if (asked.contains("ST*276*")) {
      send(exchange, Desk.status(number(asked) + 500, asked, mailbox.reported));
      return;
    }
    String levels = asked.substring(asked.indexOf("HL*1"), asked.indexOf("DMG*"));
    String set =
        "ST*271*0001*005010X279A1~\nBHT*0022*11*ZZ*20261225*1015~\n"
            + levels.replace("TRN*1", "TRN*2")
            + mailbox.said
            + "~\n";
    byte[] answer =
        Desk.envelope(
            number(asked) + 500,
            false,
            "HB",
            "005010X279A1",
            set + "SE*%d*0001~\n".formatted(set.split("~").length));
    send(exchange, answer);
  }

  private static int number(String asked) {
    return Integer.parseInt(asked.substring(90, 99));
  }

  private static void send(HttpExchange exchange, byte[] answer) throws IOException {
    exchange.getResponseHeaders().set("Content-Type", "application/edi-x12");
    exchange.sendResponseHeaders(200, answer.length);
    exchange.getResponseBody().write(answer);
  }

  private static boolean isSigned(HttpExchange exchange, String path, byte[] body) {
    String time = exchange.getRequestHeaders().getFirst("X-CB-Timestamp");
    String given = exchange.getRequestHeaders().getFirst("X-CB-Signature");
    return time != null
        && ExchangeSignature.of(SECRET, time, exchange.getRequestMethod(), path, sha256(body))
            .equals(given);
  }

  private static List<Map<String, Object>> offers(Mailbox mailbox) {
    return mailbox.offers.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(
            offer ->
                Map.<String, Object>of(
                    "id", offer.getKey(),
                    "name", mailbox.names.getOrDefault(offer.getKey(), offer.getKey() + ".txt"),
                    "size", offer.getValue().length,
                    "sha256", mailbox.hashes.get(offer.getKey()),
                    "createdAt", "2026-12-25T10:00:00Z"))
        .toList();
  }

  private static void content(HttpExchange exchange, Mailbox mailbox, byte[] content)
      throws IOException {
    exchange.sendResponseHeaders(200, content.length == 0 ? -1 : content.length);
    int end = mailbox.cutAfter < 0 ? content.length : mailbox.cutAfter;
    exchange.getResponseBody().write(content, 0, end / 2);
    exchange.getResponseBody().flush();
    if (content.length > MANY) {
      pause();
      mailbox.halfWay.run();
    }
    exchange.getResponseBody().write(content, end / 2, end - end / 2);
  }

  private static void endless(HttpExchange exchange) throws IOException {
    exchange.sendResponseHeaders(200, 0);
    while (true) {
      exchange.getResponseBody().write(' ');
      exchange.getResponseBody().flush();
      pause();
    }
  }

  private static void pause() {
    try {
      Thread.sleep(HALF_A_SECOND);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private static void standing(HttpExchange exchange, Mailbox mailbox, String number)
      throws IOException {
    byte[] known = mailbox.stored.get(number);
    answer(
        exchange,
        "Standing",
        known == null
            ? Map.of("state", "NOT_RECEIVED")
            : Map.of("state", "RECEIVED", "receipt", receipt(number, known)));
  }

  private static Map<String, Object> receipt(String number, byte[] content) {
    return Map.of(
        "receipt",
        "00000000-0000-4000-8000-000000000001",
        "name",
        "a.txt",
        "controlNumber",
        Integer.parseInt(number),
        "sha256",
        sha256(content),
        "receivedAt",
        "2026-12-25T10:00:00Z");
  }

  private static void take(HttpExchange exchange, Mailbox mailbox, byte[] body) throws IOException {
    String number = new String(body, 90, 9, US_ASCII);
    mailbox.bodies.add(sha256(body));
    CountDownLatch held = mailbox.heldPut;
    mailbox.heldPut = null;
    if (held != null && !mailbox.keepBeforeWaiting) {
      await(held);
    }
    byte[] first =
        mailbox.forgets ? mailbox.stored.get(number) : mailbox.stored.putIfAbsent(number, body);
    if (held != null && mailbox.keepBeforeWaiting) {
      await(held);
    }
    boolean isOther = first != null && !Arrays.equals(first, body);
    if (isOther) {
      exchange.sendResponseHeaders(409, -1);
      return;
    }
    Map<String, Object> receipt = receipt(number, body);
    mailbox.receipts.add(receipt);
    answer(exchange, "Receipt", receipt);
  }

  private static void await(CountDownLatch held) {
    try {
      held.await(Duration.ofSeconds(20).toSeconds(), TimeUnit.SECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }

  private static void answer(HttpExchange exchange, String schema, Object content)
      throws IOException {
    String text = JsonMapper.shared().writeValueAsString(content);
    if (!PartnerContract.faults(schema, text).isEmpty()) {
      throw new IllegalStateException("the stub does not answer as agreed: " + text);
    }
    byte[] body = text.getBytes(US_ASCII);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, body.length);
    exchange.getResponseBody().write(body);
  }
}
