package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
class PartnerCheckIT {

  private static final Duration LIMIT = Duration.ofSeconds(20);
  private static final AtomicInteger ASKED = new AtomicInteger();
  private static final HttpServer PARTNER = partner();
  private static volatile int status = 204;

  @Autowired private RabbitTemplate rabbit;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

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
    UUID refused = UUID.randomUUID();
    UUID answered = UUID.randomUUID();

    status = 503;
    ping(refused);
    await().atMost(LIMIT).until(() -> ASKED.get() == 1);
    status = 204;
    ping(answered);

    await().atMost(LIMIT).until(() -> !answers().isEmpty());
    assertThat(answers()).containsExactly(answered);
    assertThat(ASKED).hasValue(2);
  }

  private void ping(UUID check) {
    String job =
        """
        {"eventId": "%s", "eventType": "PartnerPing", "schemaVersion": 1,
         "occurredAt": "2027-01-04T10:00:00Z", "tenantId": "%s", "payload": {"checkId": "%s"}}
        """
            .formatted(UUID.randomUUID(), TenantScope.SYSTEM, check);
    rabbit.convertAndSend(
        "cb.work",
        "cb.platform.ping",
        job,
        message -> {
          message.getMessageProperties().setHeader("x-cb-tenant", TenantScope.SYSTEM.toString());
          return message;
        });
  }

  private List<UUID> answers() {
    return TenantContext.<List<UUID>, RuntimeException>call(
        TenantScope.system(null),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    transaction ->
                        database
                            .sql(
                                """
                                select (payload -> 'payload' ->> 'checkId')::uuid from outbox
                                 where type = 'SystemCheckAnswered'
                                   and payload -> 'payload' ->> 'part' = 'PARTNER'
                                """)
                            .query(UUID.class)
                            .list()));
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
            ASKED.incrementAndGet();
          });
      server.start();
      return server;
    } catch (IOException noPort) {
      throw new IllegalStateException(noPort);
    }
  }
}
