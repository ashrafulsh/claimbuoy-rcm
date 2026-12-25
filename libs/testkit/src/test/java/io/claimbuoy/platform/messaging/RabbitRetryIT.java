package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.WORK;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.claimbuoy.testkit.LocalService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageBuilderSupport;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

class RabbitRetryIT extends MessagingTest {

  private static final int NEVER_WORKS = 1000;
  private static final int LIMIT = 5;

  @Autowired private RabbitTemplate rabbit;
  @Autowired private AmqpAdmin admin;

  @Test
  void poisonMessageDeadLettersAfterLimit() {
    UUID job = enqueue(List.of(job(NEVER_WORKS))).getFirst();

    DeadLetter letter = awaitLetter(job);

    assertThat(effects.tries(job)).hasSize(LIMIT + 1);
    assertThat(letter.attempts()).isEqualTo(LIMIT + 1);
    assertThat(letter.tenantId()).isEqualTo(Effects.TENANT);
    pause(Duration.ofSeconds(3));
    assertThat(effects.tries(job)).hasSize(LIMIT + 1);
  }

  @Test
  void waitGrowsBetweenTries() {
    UUID job = enqueue(List.of(job(NEVER_WORKS))).getFirst();
    awaitLetter(job);

    List<Instant> tries = effects.tries(job);
    List<Long> gaps =
        IntStream.range(1, tries.size())
            .mapToObj(next -> Duration.between(tries.get(next - 1), tries.get(next)).toMillis())
            .toList();

    assertThat(gaps).allMatch(gap -> gap >= 200);
    assertThat(gaps.getLast()).isGreaterThan(gaps.getFirst() + 200);
  }

  @Test
  void aShortFailureEndsWithOneEffect() {
    UUID entity = UUID.randomUUID();
    UUID job = enqueue(List.of(Effects.message(WORK, entity, 1, 2))).getFirst();

    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).equals(List.of(1)));

    assertThat(effects.tries(job)).hasSize(3);
    assertThat(letterOf(job)).isEmpty();
  }

  @Test
  void aDatabaseThatIsAwayUsesNoTry() {
    relays.stop();
    UUID entity = UUID.randomUUID();
    UUID job = enqueue(List.of(Effects.message(WORK, entity, 1, 0))).getFirst();
    String body = bodyOf(job);
    LocalService.POSTGRES.pause();

    send(body, job, Effects.TENANT.toString());
    pause(Duration.ofSeconds(20));
    LocalService.POSTGRES.resume();

    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).equals(List.of(1)));
    assertThat(letterOf(job)).isEmpty();
  }

  @Test
  void aStrangeTraceHeaderChangesNothing() {
    relays.stop();
    UUID entity = UUID.randomUUID();
    UUID job = enqueue(List.of(Effects.message(WORK, entity, 1, 0))).getFirst();

    rabbit.send(
        Topology.WORK,
        WORK,
        MessageBuilder.withBody(bodyOf(job).getBytes(UTF_8))
            .setMessageId(job.toString())
            .setHeader(RabbitBroker.TENANT, Effects.TENANT.toString())
            .setHeader(Traces.HEADER, 7)
            .build());

    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).equals(List.of(1)));
  }

  @Test
  void aJobForAPersonOvertakesThoseOfTheNight() {
    relays.stop();
    UUID entity = UUID.randomUUID();
    List<Message> jobs = new ArrayList<>();
    for (int number = 1; number <= 200; number++) {
      jobs.add(Effects.message(WORK, entity, number, 0).withPriority(1));
    }
    jobs.add(Effects.message(WORK, entity, 201, 0).withPriority(5));
    enqueue(jobs);
    relays.start();

    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).size() == 201);

    assertThat(effects.numbers(WORK, entity).getLast()).isNotEqualTo(201);
  }

  @Test
  void aSecondDeliveryHasNoSecondEffect() {
    UUID entity = UUID.randomUUID();
    UUID job = enqueue(List.of(Effects.message(WORK, entity, 1, 0))).getFirst();
    await().atMost(PATIENCE).until(() -> effects.numbers(WORK, entity).equals(List.of(1)));

    send(bodyOf(job), job, Effects.TENANT.toString());
    UUID after = enqueue(List.of(Effects.message(WORK, entity, 2, 0))).getFirst();

    await().atMost(PATIENCE).until(() -> !effects.tries(after).isEmpty());
    assertThat(effects.tries(job)).hasSize(1);
  }

  @Test
  void deadLetterSurvivesFullOrMissingTarget() {
    String dead = WORK + Catalogue.Queue.DEAD;
    admin.deleteQueue(dead);
    UUID job = enqueue(List.of(job(NEVER_WORKS))).getFirst();
    await().atMost(PATIENCE).until(() -> effects.tries(job).size() == LIMIT + 1);
    pause(Duration.ofSeconds(2));

    admin.initialize();

    await().atMost(Duration.ofMinutes(4)).until(() -> letterOf(job).isPresent());
  }

  @Test
  void aJobWithoutItsTenantOrWithAnotherIsADeadLetterAtOnce() {
    relays.stop();
    UUID missing = enqueue(List.of(job(0))).getFirst();
    UUID foreign = enqueue(List.of(job(0))).getFirst();

    send(bodyOf(missing), missing, null);
    send(bodyOf(foreign), foreign, Effects.OTHER_TENANT.toString());

    assertThat(List.of(awaitLetter(missing), awaitLetter(foreign)))
        .allSatisfy(letter -> assertThat(letter.error()).contains("x-cb-tenant"))
        .allSatisfy(letter -> assertThat(letter.attempts()).isEqualTo(1));
    assertThat(effects.tries(missing)).isEmpty();
    assertThat(effects.tries(foreign)).isEmpty();
  }

  @Test
  void aRefusedJobIsKeptAlsoWhenItCameWithALimitInTime() {
    relays.stop();
    UUID job = enqueue(List.of(job(0))).getFirst();

    rabbit.send(
        Topology.WORK,
        WORK,
        MessageBuilder.withBody(bodyOf(job).getBytes(UTF_8))
            .setMessageId(job.toString())
            .setExpiration("1000")
            .build());
    awaitLetter(job);
    pause(Duration.ofSeconds(2));

    assertThat(letterOf(job)).isPresent();
  }

  private static Message job(int failures) {
    return Effects.message(WORK, UUID.randomUUID(), 1, failures);
  }

  private String bodyOf(UUID job) {
    return recordOf(job).value();
  }

  private void send(String body, UUID id, String tenant) {
    MessageBuilderSupport<org.springframework.amqp.core.Message> job =
        MessageBuilder.withBody(body.getBytes(UTF_8)).setMessageId(id.toString());
    if (tenant != null) {
      job.setHeader(RabbitBroker.TENANT, tenant);
    }
    rabbit.send(Topology.WORK, WORK, job.build());
  }

  private DeadLetter awaitLetter(UUID job) {
    return await()
        .atMost(Duration.ofSeconds(40))
        .until(() -> letterOf(job), Optional::isPresent)
        .orElseThrow();
  }

  private Optional<DeadLetter> letterOf(UUID job) {
    return letters.list(null, 1, null).items().stream()
        .filter(letter -> letter.id().equals("job:" + WORK + ":" + job))
        .findFirst();
  }
}
