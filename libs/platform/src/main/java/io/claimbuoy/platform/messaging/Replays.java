package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.toSet;

import io.claimbuoy.platform.messaging.Inbox.Parked;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Replays implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(Replays.class);

  private final Map<String, EventReader> readers;
  private final Work work;
  private final Inbox inbox;
  private final DeadTopics dead;
  private final Catalogue catalogue;
  private final ExecutorService background =
      Executors.newSingleThreadExecutor(Thread.ofPlatform().name("replay").daemon().factory());

  Replays(
      Map<String, EventReader> readers,
      Work work,
      Inbox inbox,
      DeadTopics dead,
      Catalogue catalogue) {
    this.readers = readers;
    this.work = work;
    this.inbox = inbox;
    this.dead = dead;
    this.catalogue = catalogue;
  }

  void begin(String consumer, String key, UUID tenant) {
    background.execute(
        () -> {
          try {
            replay(consumer, key, tenant);
          } catch (RuntimeException failure) {
            LOG.atWarn()
                .setCause(failure)
                .addKeyValue("consumer", consumer)
                .log("a replay stopped");
          }
        });
  }

  void replay(String consumer, String key, UUID tenant) {
    TenantScope scope =
        tenant.equals(TenantScope.SYSTEM)
            ? TenantScope.system(null)
            : TenantScope.wholeTenant(tenant);
    int freed = 0;
    while (true) {
      List<Parked> waiting = work.in(scope, () -> inbox.parked(consumer, key));
      if (waiting.isEmpty()) {
        LOG.atInfo().addKeyValue("consumer", consumer).log("{} parked events are handled", freed);
        return;
      }
      Set<UUID> asked = waiting.stream().map(Parked::eventId).collect(toSet());
      Map<UUID, ConsumerRecord<String, String>> letters = dead.read(waiting);
      for (int left = waiting.size(); left > 0; left--) {
        if (!isFreed(consumer, key, scope, asked, letters)) {
          return;
        }
        freed++;
      }
    }
  }

  private boolean isFreed(
      String consumer,
      String key,
      TenantScope scope,
      Set<UUID> asked,
      Map<UUID, ConsumerRecord<String, String>> letters) {
    UUID[] current = new UUID[1];
    try {
      return work.in(
          scope,
          () -> {
            Optional<Parked> first = inbox.firstParked(consumer, key);
            if (first.isEmpty() || !asked.contains(first.get().eventId())) {
              return first.isPresent();
            }
            current[0] = first.get().eventId();
            ConsumerRecord<String, String> letter = letters.get(current[0]);
            if (letter == null) {
              throw new MessageRefused("The dead letter topic does not hold this event any more.");
            }
            Event event = Received.again(letter, catalogue.topic(first.get().source()), current[0]);
            readers.get(consumer).apply(List.of(event));
            inbox.replayed(consumer, current[0]);
            return true;
          });
    } catch (RuntimeException failure) {
      if (current[0] == null || work.isOutage(failure)) {
        throw failure;
      }
      LOG.atWarn()
          .setCause(failure)
          .addKeyValue("consumer", consumer)
          .log("the event {} failed again", current[0]);
      work.in(
          scope,
          () -> {
            inbox.failedAgain(consumer, current[0], PollListener.nameOf(failure));
            return null;
          });
      return false;
    }
  }

  @Override
  public void close() {
    background.shutdownNow();
  }
}
