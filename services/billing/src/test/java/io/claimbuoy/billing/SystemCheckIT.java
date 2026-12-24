package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.LocalService;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = BillingServices.class)
class SystemCheckIT {

  private static final String CHECKS = "/api/billing/v1/system-checks";
  private static final Duration LIMIT = Duration.ofSeconds(20);
  private static final Duration AFTER_AN_OUTAGE = Duration.ofSeconds(40);

  @Autowired private RestTestClient client;
  @Autowired private JdbcClient database;
  @Autowired private StringRedisTemplate redis;
  @Autowired private AnsweringPartner partner;
  @Autowired private SystemChecks checks;
  @Autowired private PlatformTransactionManager transactions;

  @BeforeEach
  void signInAsThePlatform() {
    client =
        client
            .mutate()
            .defaultHeader("Authorization", "Bearer " + SignedTokens.LOCAL.platformAdmin())
            .build();
  }

  @AfterEach
  void bringEverythingBack() {
    Stream.of(LocalService.POSTGRES, LocalService.KAFKA, LocalService.RABBIT, LocalService.REDIS)
        .forEach(LocalService::resume);
    partner.answers = true;
  }

  @Test
  void travelsThroughKafkaAndRabbit() {
    UUID id = startedId();

    Check check = finished(id);

    assertThat(check.status()).isEqualTo("PASSED");
    assertThat(check.states())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "POSTGRES", "ANSWERED",
                "KAFKA", "ANSWERED",
                "RABBIT", "ANSWERED",
                "REDIS", "ANSWERED",
                "SEARCH", "OFF"));
    assertThat(redis.opsForValue().get("cb:check:last")).isEqualTo(id.toString());
    assertThat(redis.getExpire("cb:check:last")).isBetween(1L, 60L);
    assertThat(storedStatus(id)).isEqualTo("PASSED");
    assertThat(faultsOfWhatWasSentFor(id)).hasSizeGreaterThan(1).containsOnly(List.of());
  }

  @Test
  void silentPartnerFailsTheCheckAndIsNamed() {
    partner.answers = false;
    UUID id = startedId();

    Check check = finished(id);

    assertThat(check.status()).isEqualTo("FAILED");
    assertThat(check.states())
        .containsEntry("RABBIT", "MISSING")
        .containsEntry("KAFKA", "ANSWERED");
    await().atMost(LIMIT).untilAsserted(() -> assertThat(storedStatus(id)).isEqualTo("FAILED"));
  }

  @Test
  void refusedStartAnnouncesNothing() {
    long before = announced();

    assertThatThrownBy(
            () ->
                TenantContext.call(
                    TenantScope.system(null),
                    () ->
                        new TransactionTemplate(transactions)
                            .execute(
                                status -> {
                                  checks.start();
                                  throw new IllegalStateException("undone");
                                })))
        .hasMessage("undone");

    assertThat(announced()).isEqualTo(before);
  }

  @Test
  void checkStartsWhileKafkaIsAwayAndNamesIt() {
    LocalService.KAFKA.pause();

    Check check = finished(startedId());

    assertThat(check.status()).isEqualTo("FAILED");
    assertThat(check.states()).containsEntry("KAFKA", "MISSING").containsEntry("REDIS", "ANSWERED");
  }

  @Test
  void databaseOutageGivesAProblemAndRecoversAlone() {
    LocalService.POSTGRES.pause();

    client
        .post()
        .uri(CHECKS)
        .exchange()
        .expectStatus()
        .isEqualTo(503)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:claimbuoy:problem:database-unavailable");
    client.get().uri("/actuator/health/readiness").exchange().expectStatus().isEqualTo(503);
    client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();

    LocalService.POSTGRES.resume();
    await()
        .atMost(AFTER_AN_OUTAGE)
        .untilAsserted(
            () -> client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk());
  }

  @Test
  void lateAnswerLeavesAFinishedCheckAlone() {
    UUID id =
        database
            .sql(
                """
                insert into system_check (status, started_at, finished_at)
                values ('FAILED', now(), now())
                returning id
                """)
            .query(UUID.class)
            .single();

    checks.answered(Map.of(id, Set.of(Tier.KAFKA)));

    assertThat(storedStatus(id)).isEqualTo("FAILED");
    assertThat(read(id).states()).containsEntry("KAFKA", "WAITING");
  }

  @Test
  void unknownCheckIsNotFound() {
    client
        .get()
        .uri(CHECKS + "/" + new UUID(7, 7))
        .exchange()
        .expectStatus()
        .isNotFound()
        .expectBody()
        .jsonPath("$.type")
        .isEqualTo("urn:claimbuoy:problem:check-not-found");
  }

  private long announced() {
    return TenantContext.<Long, RuntimeException>call(
        TenantScope.system(null),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql("select count(*) from outbox where type = 'SystemCheckStarted'")
                            .query(Long.class)
                            .single()));
  }

  private List<List<String>> faultsOfWhatWasSentFor(UUID check) {
    return TenantContext.<List<List<String>>, RuntimeException>call(
        TenantScope.system(null),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql(
                                """
                                select destination, payload::text from outbox
                                 where payload -> 'payload' ->> 'checkId' = ?
                                """)
                            .param(check.toString())
                            .query(
                                (row, _) ->
                                    EventContract.faults(row.getString(1), row.getString(2)))
                            .list()));
  }

  private UUID startedId() {
    record Started(UUID id) {}
    return client
        .post()
        .uri(CHECKS)
        .exchange()
        .expectStatus()
        .isAccepted()
        .expectBody(Started.class)
        .returnResult()
        .getResponseBody()
        .id();
  }

  private Check finished(UUID id) {
    return await().atMost(LIMIT).until(() -> read(id), check -> !check.status().equals("RUNNING"));
  }

  private Check read(UUID id) {
    return client
        .get()
        .uri(CHECKS + "/" + id)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(Check.class)
        .returnResult()
        .getResponseBody();
  }

  private String storedStatus(UUID id) {
    return database
        .sql("select status from system_check where id = ?")
        .param(id)
        .query(String.class)
        .single();
  }

  record Check(UUID id, String status, List<Row> tiers) {

    record Row(String tier, String state) {}

    Map<String, String> states() {
      return tiers.stream().collect(Collectors.toMap(Row::tier, Row::state));
    }
  }

  static class AnsweringPartner {

    private record Ping(Payload payload) {

      record Payload(UUID checkId) {}
    }

    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private volatile boolean answers = true;

    AnsweringPartner(Outbox outbox, PlatformTransactionManager transactions) {
      this.outbox = outbox;
      this.transaction = new TransactionTemplate(transactions);
    }

    @RabbitListener(queues = "cb.platform.ping")
    void receive(byte[] job) {
      if (answers) {
        UUID check = JsonMapper.shared().readValue(job, Ping.class).payload().checkId();
        TenantContext.call(
            TenantScope.system(null),
            () ->
                transaction.execute(
                    status -> {
                      outbox.publish(
                          List.of(
                              new Message(
                                  "cb.platform.check.v1",
                                  "SystemCheckAnswered",
                                  check,
                                  null,
                                  Map.of("checkId", check, "part", "PARTNER"))));
                      return true;
                    }));
      }
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Partner {

    @Bean
    Declarables queueOfThePartner() {
      Queue pings = QueueBuilder.durable("cb.platform.ping").quorum().build();
      return new Declarables(
          pings, BindingBuilder.bind(pings).to(new TopicExchange("cb.work")).with(pings.getName()));
    }

    @Bean
    AnsweringPartner answeringPartner(Outbox outbox, PlatformTransactionManager transactions) {
      return new AnsweringPartner(outbox, transactions);
    }
  }
}
