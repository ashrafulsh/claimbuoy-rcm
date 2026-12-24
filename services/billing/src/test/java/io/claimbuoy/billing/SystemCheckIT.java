package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import io.claimbuoy.testkit.LocalService;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
    assertThat(redis.opsForValue().get("cb:slice:last")).isEqualTo(id.toString());
    assertThat(redis.getExpire("cb:slice:last")).isBetween(1L, 60L);
    assertThat(storedStatus(id)).isEqualTo("PASSED");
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

    checks.answered(id, Tier.KAFKA);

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

    private final SliceMessages messages;
    private volatile boolean answers = true;

    AnsweringPartner(SliceMessages messages) {
      this.messages = messages;
    }

    @RabbitListener(queues = SliceMessages.QUEUE)
    void receive(String checkId) {
      if (answers) {
        messages.publish(
            new SliceEvent(SliceEvent.Kind.PARTNER_ANSWERED, UUID.fromString(checkId)));
      }
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Partner {

    @Bean
    AnsweringPartner answeringPartner(SliceMessages messages) {
      return new AnsweringPartner(messages);
    }
  }
}
