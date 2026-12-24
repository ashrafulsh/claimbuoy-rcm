package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

final class DeadLetters {

  private record Place(Instant at, UUID message, String reader) {
    static final Place FIRST = new Place(Instant.parse("9999-01-01T00:00:00Z"), new UUID(0, 0), "");
  }

  private record Row(String consumer, String key, UUID tenant) {}

  private static final Set<String> STATES = Set.of(DeadLetter.OPEN, "REPLAYED", "DISCARDED");
  private static final String LIST =
      """
      select * from (
        (select 'event:' || consumer || ':' || event_id as id, 'EVENT' as kind, source,
                consumer as reader, type, event_id as message_id, tenant_id, received_at as at,
                attempts, error_class as error, state
           from inbox
          where state = :state and state <> 'DONE'
            and (received_at, event_id, consumer) < (:at, :message, :reader)
          order by received_at desc, event_id desc, consumer desc
          limit :size)
        union all
        (select 'unsent:' || id, 'UNSENT', destination, '', type, id, tenant_id, created_at,
                attempts, failed_reason, 'PARKED'
           from outbox
          where sent_at is null and failed_reason is not null and :state = 'PARKED'
            and (created_at, id, '') < (:at, :message, :reader)
          order by created_at desc, id desc
          limit :size)) as letters
       order by at desc, message_id desc, reader desc
       limit :size
      """;

  private final JdbcClient database;
  private final TransactionTemplate relay;
  private final Catalogue catalogue;
  private final String service;
  private final DeadJobs jobs;
  private final Replays replays;
  private final Inbox inbox;
  private final Work work;
  private final Audit audit;

  DeadLetters(
      JdbcClient database,
      TransactionTemplate relay,
      Catalogue catalogue,
      String service,
      DeadJobs jobs,
      Replays replays,
      Inbox inbox,
      Work work,
      Audit audit) {
    this.database = database;
    this.relay = relay;
    this.catalogue = catalogue;
    this.service = service;
    this.jobs = jobs;
    this.replays = replays;
    this.inbox = inbox;
    this.work = work;
    this.audit = audit;
  }

  Page<DeadLetter> list(String wanted, Integer limit, String cursor) {
    String state = wanted == null ? DeadLetter.OPEN : wanted;
    if (!STATES.contains(state)) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "state-unknown", "The state is PARKED, REPLAYED or DISCARDED.");
    }
    int size = Page.size(limit);
    Place from = place(cursor);
    List<DeadLetter> rows =
        database
            .sql(LIST)
            .param("state", state)
            .param("at", Timestamp.from(from.at()))
            .param("message", from.message())
            .param("reader", from.reader())
            .param("size", size + 1)
            .query(DeadLetter.class)
            .list();
    Page<DeadLetter> page =
        Page.of(rows, size, last -> last.at() + "|" + last.messageId() + "|" + last.reader());
    if (cursor != null || !state.equals(DeadLetter.OPEN)) {
      return page;
    }
    List<DeadLetter> all = new ArrayList<>();
    workQueues().forEach(queue -> all.addAll(jobs.of(queue)));
    all.addAll(page.items());
    return new Page<>(all, page.next());
  }

  List<Catalogue.Queue> workQueues() {
    return catalogue.queues().stream()
        .filter(queue -> queue.reader().equals(service) && queue.retry() != null)
        .toList();
  }

  private static Place place(String cursor) {
    if (cursor == null) {
      return Place.FIRST;
    }
    String[] parts = Page.after(cursor).split("\\|", 3);
    try {
      return new Place(Instant.parse(parts[0]), UUID.fromString(parts[1]), parts[2]);
    } catch (DateTimeParseException
        | IllegalArgumentException
        | ArrayIndexOutOfBoundsException wrong) {
      throw Page.wrongCursor();
    }
  }

  String replay(String id) {
    String[] parts = parts(id);
    return switch (parts[0]) {
      case "event" -> {
        Row row = parked(parts);
        record(AuditAction.DEAD_LETTER_REPLAYED, id, row.tenant(), null);
        replays.begin(row.consumer(), row.key(), row.tenant());
        yield row.tenant().toString();
      }
      case "job" ->
          jobs.replay(
                  queue(parts),
                  parts[2],
                  tenant -> record(AuditAction.DEAD_LETTER_REPLAYED, id, known(tenant), null))
              .orElseThrow(DeadLetters::gone);
      default ->
          unsent(
              uuid(parts[1]),
              "update outbox set failed_reason = null, attempts = 0 where id = ?",
              tenant -> record(AuditAction.DEAD_LETTER_REPLAYED, id, tenant, null));
    };
  }

  String discard(String id, String reason) {
    String[] parts = parts(id);
    return switch (parts[0]) {
      case "event" -> {
        Row row = parked(parts);
        work.in(
            scope(row.tenant()),
            () -> {
              if (!inbox.discarded(row.consumer(), uuid(parts[2]))) {
                throw gone();
              }
              record(AuditAction.DEAD_LETTER_DISCARDED, id, row.tenant(), reason);
              return null;
            });
        yield row.tenant().toString();
      }
      case "job" ->
          jobs.discard(
                  queue(parts),
                  parts[2],
                  tenant -> record(AuditAction.DEAD_LETTER_DISCARDED, id, known(tenant), reason))
              .orElseThrow(DeadLetters::gone);
      default ->
          unsent(
              uuid(parts[1]),
              "delete from outbox where id = ?",
              tenant -> record(AuditAction.DEAD_LETTER_DISCARDED, id, tenant, reason));
    };
  }

  private void record(AuditAction action, String letter, UUID tenant, String reason) {
    TenantContext.run(
        scope(tenant),
        () ->
            audit.record(
                action,
                AuditSubject.DEAD_LETTER,
                null,
                note -> note.with(AuditField.LETTER, letter).with(AuditField.REASON, reason)));
  }

  private static TenantScope scope(UUID tenant) {
    UUID actor = TenantContext.require().actor();
    return tenant.equals(TenantScope.SYSTEM)
        ? TenantScope.system(actor)
        : new TenantScope(tenant, actor, true, Set.of());
  }

  private static UUID known(String tenant) {
    try {
      return UUID.fromString(tenant);
    } catch (IllegalArgumentException unreadable) {
      return TenantScope.SYSTEM;
    }
  }

  private String unsent(UUID message, String change, Consumer<UUID> before) {
    return relay.execute(
        status -> {
          UUID tenant =
              database
                  .sql(
                      """
                      select tenant_id from outbox
                       where id = ? and failed_reason is not null and sent_at is null for update
                      """)
                  .param(message)
                  .query(UUID.class)
                  .optional()
                  .orElseThrow(DeadLetters::gone);
          before.accept(tenant);
          database.sql(change).param(message).update();
          return tenant.toString();
        });
  }

  private Row parked(String[] parts) {
    Optional<Row> row =
        database
            .sql(
                """
                select consumer, parked_key as key, tenant_id as tenant from inbox
                 where consumer = ? and event_id = ? and state = 'PARKED'
                """)
            .params(parts[1], uuid(parts[2]))
            .query(Row.class)
            .optional();
    return row.orElseThrow(DeadLetters::gone);
  }

  private static String[] parts(String id) {
    String[] parts = id.split(":", 3);
    int expected =
        switch (parts[0]) {
          case "event", "job" -> 3;
          case "unsent" -> 2;
          default -> -1;
        };
    if (parts.length != expected || id.indexOf('\0') >= 0) {
      throw gone();
    }
    return parts;
  }

  private Catalogue.Queue queue(String[] parts) {
    return workQueues().stream()
        .filter(queue -> queue.name().equals(parts[1]))
        .findFirst()
        .orElseThrow(DeadLetters::gone);
  }

  private static UUID uuid(String text) {
    try {
      return UUID.fromString(text);
    } catch (IllegalArgumentException wrong) {
      throw gone();
    }
  }

  private static RuntimeException gone() {
    return Problems.refusal(
        HttpStatus.NOT_FOUND,
        "dead-letter-gone",
        "This entry is not open any more. Load the list again.");
  }
}
