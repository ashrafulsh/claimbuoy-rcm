package io.claimbuoy.edi.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.claimbuoy.edi.application.Exchange;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class HttpExchangeTest {

  private static final byte[] QUESTION = {'Q'};
  private static final byte[] ANSWER = {'A'};

  private final CountDownLatch arrived = new CountDownLatch(20);
  private final CountDownLatch held = new CountDownLatch(1);
  private HttpServer server;
  private HttpExchange exchange;

  @BeforeEach
  void openAPartnerThatHoldsItsAnswers() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext(
        "/",
        call -> {
          try (call) {
            call.getRequestBody().readAllBytes();
            arrived.countDown();
            held.await();
            call.sendResponseHeaders(200, ANSWER.length);
            call.getResponseBody().write(ANSWER);
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
    server.start();
    exchange =
        new HttpExchange(
            RestClient.builder(),
            Set.of(origin()),
            Duration.ofMinutes(1),
            Duration.ofMinutes(1),
            JsonMapper.shared(),
            Clock.systemUTC());
  }

  private String origin() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @AfterEach
  void close() {
    held.countDown();
    server.stop(0);
  }

  @Test
  void oneQuestionThatNobodyAnswersDoesNotStopTheOthers() {
    server.createContext("/silent/realtime", call -> call.close());
    held.countDown();
    UUID partner = UUID.randomUUID();
    Exchange.Line silent = new Exchange.Line(partner, origin() + "/silent", "00");
    Exchange.Line other = new Exchange.Line(partner, origin(), "00");

    for (int times = 0; times < 20; times++) {
      assertThatThrownBy(() -> exchange.ask(silent, QUESTION, true))
          .isInstanceOf(PartnerAway.class);
    }

    assertThat(exchange.ask(other, QUESTION, false)).isEqualTo(ANSWER);
  }

  @Test
  void aPartnerThatAnswersNobodyIsLeftAloneForAWhile() {
    server.createContext("/silent/realtime", call -> call.close());
    held.countDown();
    UUID partner = UUID.randomUUID();
    Exchange.Line silent = new Exchange.Line(partner, origin() + "/silent", "00");
    Exchange.Line other = new Exchange.Line(partner, origin(), "00");

    for (int times = 0; times < 10; times++) {
      assertThatThrownBy(() -> exchange.ask(silent, QUESTION, false))
          .isInstanceOf(PartnerAway.class);
    }

    for (boolean isRepeated : new boolean[] {false, true}) {
      assertThatThrownBy(() -> exchange.ask(other, QUESTION, isRepeated))
          .hasMessageContaining("too often");
    }
  }

  @Test
  void theTwentyFirstQuestionIsRefusedWhileTwentyStillWait() throws InterruptedException {
    Exchange.Line line = new Exchange.Line(UUID.randomUUID(), origin(), "00");
    List<CompletableFuture<byte[]>> waiting =
        IntStream.range(0, 20)
            .mapToObj(
                number ->
                    CompletableFuture.supplyAsync(
                        () -> exchange.ask(line, QUESTION, false),
                        task -> Thread.ofVirtual().start(task)))
            .toList();
    assertThat(arrived.await(30, TimeUnit.SECONDS)).isTrue();

    assertThatThrownBy(() -> exchange.ask(line, QUESTION, false)).isInstanceOf(PartnerAway.class);

    assertThat(waiting).noneMatch(CompletableFuture::isDone);
    held.countDown();
    assertThat(waiting).allSatisfy(answer -> assertThat(answer.join()).isEqualTo(ANSWER));
  }
}
