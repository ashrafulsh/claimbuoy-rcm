package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("slice")
@ContextConfiguration(initializers = EdiServices.class)
class PartnerCheckIT {

  private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
  private static final HttpServer PARTNER = partner();
  private static volatile int status = 204;

  @Autowired private SliceMessages messages;
  @Autowired private Answers answers;

  @DynamicPropertySource
  static void pointAtTheStub(DynamicPropertyRegistry settings) {
    settings.add("PARTNER_ADDRESS", () -> "http://127.0.0.1:" + PARTNER.getAddress().getPort());
  }

  @AfterAll
  static void stopTheStub() {
    PARTNER.stop(0);
  }

  @Test
  void answersOnlyWhenThePartnerAnswered() {
    UUID refused = new UUID(1, 1);
    UUID answered = new UUID(2, 2);

    status = 503;
    messages.askPartner(refused);
    await().atMost(Duration.ofSeconds(20)).until(() -> asked() == 1);
    status = 204;
    messages.askPartner(answered);

    await().atMost(Duration.ofSeconds(20)).until(() -> !answers.received.isEmpty());
    assertThat(answers.received)
        .containsExactly(new SliceEvent(SliceEvent.Kind.PARTNER_ANSWERED, answered));
    assertThat(asked()).isEqualTo(2);
  }

  private static int asked() {
    return REQUESTS.size();
  }

  private static HttpServer partner() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext(
          "/sim/ping",
          exchange -> {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            REQUESTS.add(exchange.getRequestMethod());
          });
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new IllegalStateException(noPort);
    }
  }

  static class Answers {

    private final SliceMessages messages;
    private final List<SliceEvent> received = new CopyOnWriteArrayList<>();

    Answers(SliceMessages messages) {
      this.messages = messages;
    }

    @KafkaListener(topics = SliceMessages.TOPIC, groupId = "answers")
    void receive(String message) {
      received.add(messages.read(message));
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Listening {

    @Bean
    Answers answers(SliceMessages messages) {
      return new Answers(messages);
    }
  }
}
