package io.claimbuoy.platform.messaging;

import static io.claimbuoy.platform.messaging.ProbeApplication.FACTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class OutboxOrderIT extends MessagingTest {

  @Test
  void lateCommitIsNotOvertaken() throws Exception {
    UUID entity = UUID.randomUUID();
    CountDownLatch written = new CountDownLatch(1);
    CountDownLatch mayCommit = new CountDownLatch(1);

    try (ExecutorService other = Executors.newSingleThreadExecutor()) {
      Future<?> late =
          other.submit(
              () ->
                  effects.in(
                      Effects.TENANT,
                      () -> {
                        outbox.publish(List.of(Effects.message(FACTS, entity, 1, 0)));
                        written.countDown();
                        awaitQuietly(mayCommit);
                        return null;
                      }));
      written.await();
      publish(List.of(Effects.message(FACTS, entity, 2, 0)));
      Thread.sleep(Duration.ofSeconds(1));
      mayCommit.countDown();
      late.get();
    }

    await().atMost(PATIENCE).until(() -> effects.numbers("facts", entity).size() == 2);
    assertThat(effects.numbers("facts", entity)).containsExactly(1, 2);
  }

  @Test
  void aRolledBackChangeSendsNothing() {
    UUID entity = UUID.randomUUID();

    assertThatThrownBy(
            () ->
                effects.in(
                    Effects.TENANT,
                    () -> {
                      outbox.publish(List.of(Effects.message(FACTS, entity, 1, 0)));
                      throw new IllegalStateException("changed my mind");
                    }))
        .hasMessage("changed my mind");
    awaitSent(publish(List.of(Effects.message(FACTS, entity, 2, 0))), PATIENCE);

    await().atMost(PATIENCE).until(() -> !effects.numbers("facts", entity).isEmpty());
    assertThat(effects.numbers("facts", entity)).containsExactly(2);
  }

  @Test
  void aMessageNeedsAnOpenTransaction() {
    assertThatThrownBy(
            () -> outbox.publish(List.of(Effects.message(FACTS, UUID.randomUUID(), 1, 0))))
        .isInstanceOf(IllegalStateException.class);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
    }
  }
}
