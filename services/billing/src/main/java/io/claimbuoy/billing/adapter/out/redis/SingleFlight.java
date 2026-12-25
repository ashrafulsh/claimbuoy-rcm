package io.claimbuoy.billing.adapter.out.redis;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

final class SingleFlight<T> {

  private final Map<String, CompletableFuture<T>> running = new ConcurrentHashMap<>();

  T once(String key, Supplier<T> read) {
    CompletableFuture<T> mine = new CompletableFuture<>();
    CompletableFuture<T> other = running.putIfAbsent(key, mine);
    if (other != null) {
      try {
        return other.join();
      } catch (CompletionException failed) {
        throw failed.getCause() instanceof RuntimeException cause ? cause : failed;
      }
    }
    try {
      T found = read.get();
      mine.complete(found);
      return found;
    } catch (RuntimeException failure) {
      mine.completeExceptionally(failure);
      throw failure;
    } finally {
      running.remove(key);
    }
  }
}
