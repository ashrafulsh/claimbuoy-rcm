package io.claimbuoy.platform.messaging;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

final class Sends {

  private static final Duration PATIENCE = Duration.ofSeconds(8);

  private final Map<Broker.Row, CompletableFuture<String>> started = new LinkedHashMap<>();
  private final Broker.Answers answers;
  private final Function<Throwable, String> refusal;

  Sends(Broker.Answers answers, Function<Throwable, String> refusal) {
    this.answers = answers;
    this.refusal = refusal;
  }

  void add(Broker.Row row, CompletableFuture<String> refused) {
    started.put(row, refused);
  }

  void await() {
    long deadline = System.nanoTime() + PATIENCE.toNanos();
    started.forEach(
        (row, answer) -> {
          try {
            settle(
                row, answer.get(Math.max(deadline - System.nanoTime(), 0), TimeUnit.NANOSECONDS));
          } catch (ExecutionException failed) {
            String reason = refusal.apply(failed);
            if (reason == null) {
              answers.stopped().add(row.destination());
            } else {
              settle(row, reason);
            }
          } catch (TimeoutException noAnswer) {
            answers.stopped().add(row.destination());
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
  }

  private void settle(Broker.Row row, String refused) {
    if (refused == null) {
      answers.sent().add(row.seq());
    } else {
      answers.refused().put(row.seq(), refused);
    }
  }
}
