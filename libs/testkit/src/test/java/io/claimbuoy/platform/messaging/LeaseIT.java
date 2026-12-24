package io.claimbuoy.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class LeaseIT extends MessagingTest {

  private static final Duration LEASE = Duration.ofMinutes(5);
  private static final Instant NOW = Instant.parse("2026-01-05T10:00:00Z");

  private final UUID job = UUID.randomUUID();
  private final UUID first = UUID.randomUUID();
  private final UUID second = UUID.randomUUID();

  @Test
  void twoWorkersOneStep() throws Exception {
    start();
    CyclicBarrier together = new CyclicBarrier(2);
    try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
      List<Callable<Boolean>> both =
          List.of(first, second).stream()
              .<Callable<Boolean>>map(
                  token ->
                      () -> {
                        together.await();
                        return step(NOW, "READY", "SENDING", token);
                      })
              .toList();
      assertThat(workers.invokeAll(both).stream().map(Future::resultNow))
          .containsExactlyInAnyOrder(true, false);
    }
  }

  @Test
  void anEndedLeaseGoesToTheOtherAndTheFirstCannotComeBack() {
    start();
    assertThat(step(NOW, "READY", "SENDING", first)).isTrue();
    assertThat(step(NOW.plus(LEASE).minusSeconds(1), "SENDING", "SENDING", second)).isFalse();
    assertThat(step(NOW.plusSeconds(60), "SENDING", "SENDING", first)).isTrue();

    Instant later = NOW.plusSeconds(61).plus(LEASE);
    assertThat(step(later, "SENDING", "SENDING", second)).isTrue();

    assertThat(step(later.plusSeconds(1), "SENDING", "SENT", first)).isFalse();
    assertThat(step(later.plusSeconds(1), "SENDING", "SENT", second)).isTrue();
  }

  @Test
  void aStepOutOfOrderChangesNothing() {
    start();

    assertThat(step(NOW, "SENDING", "SENT", first)).isFalse();
  }

  private void start() {
    effects.in(
        Effects.TENANT,
        () ->
            database
                .sql("insert into probe_step (id, tenant_id, state) values (?, ?, 'READY')")
                .params(job, Effects.TENANT)
                .update());
  }

  private boolean step(Instant now, String expected, String next, UUID token) {
    Leases leases = new Leases(database, Clock.fixed(now, ZoneOffset.UTC));
    return effects.in(
        Effects.TENANT, () -> leases.step("probe_step", job, expected, next, token, LEASE));
  }
}
