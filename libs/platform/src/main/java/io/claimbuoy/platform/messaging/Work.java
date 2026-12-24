package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.partitioningBy;
import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.micrometer.core.instrument.Counter;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

final class Work {

  private final Inbox inbox;
  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final Counter duplicates;

  Work(Inbox inbox, JdbcClient database, TransactionTemplate transaction, Counter duplicates) {
    this.inbox = inbox;
    this.database = database;
    this.transaction = transaction;
    this.duplicates = duplicates;
  }

  List<Received> apply(String consumer, EventReader reader, List<Received> batch) {
    return in(
        batch.getFirst().scope(),
        () -> {
          Inbox.Taken taken = inbox.take(consumer, entries(batch));
          Set<UUID> fresh = taken.fresh();
          List<Event> events =
              batch.stream()
                  .filter(received -> fresh.remove(received.id()))
                  .map(Received::event)
                  .toList();
          if (!events.isEmpty()) {
            reader.apply(events);
          }
          List<Received> behind =
              batch.stream().filter(received -> taken.behind().remove(received.id())).toList();
          duplicates.increment(batch.size() - events.size() - behind.size());
          return behind;
        });
  }

  void park(
      String consumer, Received failed, Map<UUID, Inbox.Place> places, int attempts, String error) {
    in(
        failed.scope(),
        () -> {
          inbox.park(consumer, entries(List.of(failed)), places, attempts, error);
          return null;
        });
  }

  List<Received> parkBehind(String consumer, List<Received> behind, Map<UUID, Inbox.Place> places) {
    return in(
        behind.getFirst().scope(),
        () -> {
          Set<String> parked =
              inbox.stillParked(consumer, behind.stream().map(Received::key).toList());
          Map<Boolean, List<Received>> split =
              behind.stream().collect(partitioningBy(received -> parked.contains(received.key())));
          inbox.park(consumer, entries(split.get(true)), places, 0, null);
          return split.get(false);
        });
  }

  void handle(JobWorker worker, Event job) {
    if (worker.isLeased()) {
      TenantContext.run(job.scope(), () -> worker.handle(job));
      return;
    }
    Inbox.Entry entry =
        new Inbox.Entry(job.eventId(), worker.queue(), worker.queue(), job.eventType());
    in(
        job.scope(),
        () -> {
          if (inbox.take(worker.queue(), List.of(entry)).fresh().isEmpty()) {
            duplicates.increment();
          } else {
            worker.handle(job);
          }
          return null;
        });
  }

  <T> T in(TenantScope scope, Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        scope, () -> transaction.execute(status -> work.get()));
  }

  boolean isOutage(RuntimeException failure) {
    return lostItsConnection(failure) && !databaseAnswers();
  }

  private static boolean lostItsConnection(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DataAccessResourceFailureException
          || cause instanceof CannotCreateTransactionException
          || cause instanceof SQLException sql
              && sql.getSQLState() != null
              && sql.getSQLState().startsWith("08")) {
        return true;
      }
    }
    return false;
  }

  private boolean databaseAnswers() {
    try {
      return database.sql("select true").query(Boolean.class).single();
    } catch (RuntimeException away) {
      return false;
    }
  }

  private static List<Inbox.Entry> entries(List<Received> batch) {
    return batch.stream()
        .collect(toMap(Received::id, Work::entry, (first, again) -> first))
        .values()
        .stream()
        .toList();
  }

  private static Inbox.Entry entry(Received received) {
    return new Inbox.Entry(
        received.id(), received.key(), received.record().topic(), received.type());
  }
}
