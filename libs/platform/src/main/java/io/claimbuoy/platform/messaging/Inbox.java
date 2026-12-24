package io.claimbuoy.platform.messaging;

import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.partitioningBy;
import static java.util.stream.Collectors.toSet;

import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

final class Inbox {

  record Entry(UUID id, String key, String source, String type) {}

  record Taken(Set<UUID> fresh, Set<UUID> behind) {}

  record Place(int partition, long offset) {}

  record Parked(UUID eventId, String source, int partition, long offset) {}

  private record Answer(UUID id, boolean waits) {}

  private static final String TAKE =
      """
      with given as (
        select * from unnest(:ids, :keys, :sources, :types) as g(id, key, source, type)),
      parked as (
        select distinct p.parked_key as key from inbox p
         where p.consumer = :consumer and p.state = 'PARKED' and p.parked_key = any(:keys)),
      behind as (
        select g.id from given g join parked using (key)
         where not exists (
           select from inbox i where i.consumer = :consumer and i.event_id = g.id)),
      fresh as (
        insert into inbox (consumer, event_id, tenant_id, source, type, received_at)
        select :consumer, g.id, :tenant, g.source, g.type, :now from given g
         where not exists (select from parked where parked.key = g.key)
         order by g.id
        on conflict do nothing
        returning event_id)
      select event_id as id, false as waits from fresh
      union all
      select id, true from behind
      """;
  private static final String PARK =
      """
      insert into inbox
        (consumer, event_id, tenant_id, parked_key, source, type, attempts, error_class, state,
         received_at, kept_partition, kept_offset)
      select :consumer, g.id, :tenant, g.key, g.source, g.type, :attempts, :error, 'PARKED',
             :now, g.kept_partition, g.kept_offset
        from unnest(:ids, :keys, :sources, :types, :partitions, :offsets)
          as g(id, key, source, type, kept_partition, kept_offset)
      on conflict do nothing
      """;

  private final JdbcClient database;
  private final Clock clock;

  Inbox(JdbcClient database, Clock clock) {
    this.database = database;
    this.clock = clock;
  }

  Taken take(String consumer, List<Entry> entries) {
    Map<Boolean, Set<UUID>> answers =
        given(database.sql(TAKE), consumer, entries).query(Answer.class).list().stream()
            .collect(partitioningBy(Answer::waits, mapping(Answer::id, toSet())));
    return new Taken(answers.get(false), answers.get(true));
  }

  Set<String> stillParked(String consumer, Collection<String> keys) {
    lock(consumer, keys);
    return Set.copyOf(
        database
            .sql(
                """
                select distinct parked_key from inbox
                 where consumer = :consumer and state = 'PARKED' and parked_key = any(:keys)
                """)
            .param("consumer", consumer)
            .param("keys", keys.toArray(String[]::new))
            .query(String.class)
            .list());
  }

  private void lock(String consumer, Collection<String> keys) {
    database
        .sql(
            """
            select pg_advisory_xact_lock(hashtextextended(:consumer || ' ' || key, 0))
              from (select distinct key from unnest(:keys) as key order by key) as ordered
            """)
        .param("consumer", consumer)
        .param("keys", keys.toArray(String[]::new))
        .query((row, number) -> number)
        .list();
  }

  void park(
      String consumer, List<Entry> entries, Map<UUID, Place> places, int attempts, String error) {
    List<Place> kept = entries.stream().map(entry -> places.get(entry.id())).toList();
    given(database.sql(PARK), consumer, entries)
        .param("attempts", attempts)
        .param("error", error)
        .param("partitions", kept.stream().map(Place::partition).toArray(Integer[]::new))
        .param("offsets", kept.stream().map(Place::offset).toArray(Long[]::new))
        .update();
  }

  private JdbcClient.StatementSpec given(
      JdbcClient.StatementSpec statement, String consumer, List<Entry> entries) {
    return statement
        .param("consumer", consumer)
        .param("tenant", TenantContext.require().tenant())
        .param("now", Timestamp.from(clock.instant()))
        .param("ids", entries.stream().map(Entry::id).toArray(UUID[]::new))
        .param("keys", entries.stream().map(Entry::key).toArray(String[]::new))
        .param("sources", entries.stream().map(Entry::source).toArray(String[]::new))
        .param("types", entries.stream().map(Entry::type).toArray(String[]::new));
  }

  Optional<Parked> firstParked(String consumer, String key) {
    lock(consumer, List.of(key));
    return database
        .sql(
            """
            select event_id, source, kept_partition as partition, kept_offset as offset from inbox
             where consumer = ? and parked_key = ? and state = 'PARKED'
             order by source, kept_offset
             limit 1
             for update
            """)
        .params(consumer, key)
        .query(Parked.class)
        .optional();
  }

  List<Parked> parked(String consumer, String key) {
    return database
        .sql(
            """
            select event_id, source, kept_partition as partition, kept_offset as offset from inbox
             where consumer = ? and parked_key = ? and state = 'PARKED'
             order by source, kept_offset
             limit 500
            """)
        .params(consumer, key)
        .query(Parked.class)
        .list();
  }

  boolean discarded(String consumer, UUID event) {
    return database
            .sql(
                """
                update inbox set state = 'DISCARDED'
                 where consumer = ? and event_id = ? and state = 'PARKED'
                """)
            .params(consumer, event)
            .update()
        == 1;
  }

  void replayed(String consumer, UUID event) {
    settle(consumer, event, "REPLAYED", null);
  }

  void failedAgain(String consumer, UUID event, String error) {
    settle(consumer, event, "PARKED", error);
  }

  private void settle(String consumer, UUID event, String state, String error) {
    database
        .sql(
            """
            update inbox
               set state = :state, attempts = attempts + 1,
                   error_class = coalesce(:error::text, error_class)
             where consumer = :consumer and event_id = :event and state = 'PARKED'
            """)
        .param("state", state)
        .param("error", error)
        .param("consumer", consumer)
        .param("event", event)
        .update();
  }
}
