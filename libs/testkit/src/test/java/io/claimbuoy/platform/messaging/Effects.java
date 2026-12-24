package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Effects {

  record Fact(int number, int failures) {}

  static final UUID TENANT = UUID.fromString("0198c000-0000-7000-8000-00000000000a");
  static final UUID OTHER_TENANT = UUID.fromString("0198c000-0000-7000-8000-00000000000b");

  private final JdbcTemplate database;
  private final TransactionTemplate transaction;
  private final Map<UUID, List<Instant>> tries = new ConcurrentHashMap<>();

  Effects(JdbcTemplate database, TransactionTemplate transaction) {
    this.database = database;
    this.transaction = transaction;
  }

  void record(String reader, List<Event> events) {
    database.batchUpdate(
        "insert into probe_effect (tenant_id, reader, event_id, entity, number)"
            + " values (?, ?, ?, ?, ?)",
        events.stream()
            .map(
                event ->
                    new Object[] {
                      TenantContext.require().tenant(),
                      reader,
                      event.eventId(),
                      UUID.fromString(event.payload().path("entity").asString()),
                      event.payload(Fact.class).number()
                    })
            .toList());
    events.forEach(this::failOnPurpose);
  }

  private void failOnPurpose(Event event) {
    List<Instant> before =
        tries.computeIfAbsent(event.eventId(), id -> new CopyOnWriteArrayList<>());
    before.add(Instant.now());
    if (before.size() <= event.payload(Fact.class).failures()) {
      throw new IllegalStateException("failed on purpose");
    }
  }

  List<Instant> tries(UUID event) {
    return tries.getOrDefault(event, List.of());
  }

  List<Integer> numbers(String reader, UUID entity) {
    return in(
        TENANT,
        () ->
            database.queryForList(
                "select number from probe_effect where reader = ? and entity = ? order by id",
                Integer.class,
                reader,
                entity));
  }

  long count(String reader) {
    return in(
        TENANT,
        () ->
            database.queryForObject(
                "select count(*) from probe_effect where reader = ?", Long.class, reader));
  }

  static List<Message> numbered(String destination, UUID entity, int count) {
    return IntStream.range(0, count)
        .mapToObj(number -> message(destination, entity, number, 0))
        .toList();
  }

  static Message message(String destination, UUID entity, int number, int failures) {
    return new Message(
        destination,
        ProbeApplication.NOTED,
        entity,
        null,
        Map.of("entity", entity, "number", number, "failures", failures));
  }

  <T> T in(UUID tenant, Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        tenant.equals(TenantScope.SYSTEM)
            ? TenantScope.system(null)
            : TenantScope.wholeTenant(tenant),
        () -> transaction.execute(status -> work.get()));
  }
}
