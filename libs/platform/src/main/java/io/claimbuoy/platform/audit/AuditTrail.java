package io.claimbuoy.platform.audit;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.Caller;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class AuditTrail {

  static final String TOPIC = "cb.audit.entry.v1";

  private static final Logger LOG = LoggerFactory.getLogger(AuditTrail.class);

  private static final String LOCK =
      """
      select set_config('app.practice_scope', '*', true), set_config('app.tenant_id', ?, true);
      insert into audit_chain_head (tenant_id) values (?::uuid) on conflict do nothing;
      select seq, hash from audit_chain_head where tenant_id = ?::uuid for update
      """;

  private static final String APPEND =
      """
      update audit_chain_head set seq = ?, hash = ? where tenant_id = ?::uuid;
      insert into audit_log
        (tenant_id, seq, id, at, actor_id, actor_kind, action, entity_type, entity_id,
         practice_id, outcome, source_ip, detail, trace_id, prev_hash, hash)
      select tenant_id, seq, id, at, actor_id, actor_kind, action, entity_type, entity_id,
             practice_id, outcome, source_ip, detail, trace_id, decode(prev_hash, 'hex'),
             decode(hash, 'hex')
        from jsonb_to_recordset(?::jsonb) as entry (
          tenant_id uuid, seq bigint, id uuid, at timestamptz, actor_id uuid, actor_kind text,
          action text, entity_type text, entity_id uuid, practice_id uuid, outcome text,
          source_ip inet, detail jsonb, trace_id text, prev_hash text, hash text);
      %s;
      select set_config('app.practice_scope', ?, true), set_config('app.tenant_id', ?, true)
      """
          .formatted(Outbox.INSERT_EVENTS);

  private record Head(long seq, byte[] hash) {}

  private final JdbcTemplate database;
  private final TransactionTemplate alone;
  private final Outbox outbox;
  private final Tracer tracer;
  private final Clock clock;
  private final String service;

  AuditTrail(
      JdbcTemplate database,
      PlatformTransactionManager transactions,
      Outbox outbox,
      Tracer tracer,
      Clock clock,
      String service) {
    this.database = database;
    this.alone = new TransactionTemplate(transactions);
    this.alone.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.outbox = outbox;
    this.tracer = tracer;
    this.clock = clock;
    this.service = service;
  }

  void writeAlone(List<AuditNote> notes) {
    try {
      TenantContext.run(
          notes.getFirst().scope().withEveryPractice(),
          () -> alone.executeWithoutResult(status -> write(notes)));
    } catch (RuntimeException failure) {
      LOG.error("an audit entry was not written, so there is no answer", failure);
      throw Problems.refusal(
          HttpStatus.SERVICE_UNAVAILABLE,
          "audit-unavailable",
          "This access cannot be recorded right now. Try again in a moment.");
    }
  }

  void write(List<AuditNote> notes) {
    TenantScope before = TenantContext.require();
    notes.stream()
        .collect(groupingBy(note -> note.scope().tenant(), TreeMap::new, toList()))
        .forEach((tenant, own) -> append(tenant, own, before));
  }

  private void append(UUID tenant, List<AuditNote> notes, TenantScope before) {
    Head head = lock(tenant);
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Span span = tracer.currentSpan();
    String trace = span == null ? null : span.context().traceId();
    List<Map<String, Object>> rows = new ArrayList<>(notes.size());
    List<Message> events = new ArrayList<>(notes.size());
    for (AuditNote note : notes) {
      Map<String, Object> row = note.columns();
      row.put("tenant_id", tenant.toString());
      row.put("seq", head.seq() + 1);
      row.put("id", UUID.randomUUID().toString());
      row.put("at", now);
      row.put("trace_id", trace);
      sayWho(row, note.scope());
      byte[] hash = HashChain.next(head.hash(), row);
      row.put("prev_hash", hex(head.hash()));
      row.put("hash", hex(hash));
      rows.add(row);
      events.add(event(row));
      head = new Head(head.seq() + 1, hash);
    }
    Head last = head;
    String sent = outbox.events(TenantScope.wholeTenant(tenant), events);
    database.execute(
        APPEND,
        (PreparedStatementCallback<Void>)
            statement -> {
              statement.setLong(1, last.seq());
              statement.setBytes(2, last.hash());
              statement.setString(3, tenant.toString());
              statement.setString(4, CanonicalJson.of(rows));
              statement.setString(5, sent);
              statement.setString(6, before.practiceSetting());
              statement.setString(7, before.tenant().toString());
              statement.execute();
              return null;
            });
  }

  private Head lock(UUID tenant) {
    return database.execute(
        LOCK,
        (PreparedStatementCallback<Head>)
            statement -> {
              statement.setString(1, tenant.toString());
              statement.setString(2, tenant.toString());
              statement.setString(3, tenant.toString());
              statement.execute();
              return last(statement);
            });
  }

  private static Head last(PreparedStatement statement) throws SQLException {
    statement.getMoreResults();
    statement.getMoreResults();
    try (ResultSet head = statement.getResultSet()) {
      head.next();
      return new Head(head.getLong(1), head.getBytes(2));
    }
  }

  @SuppressWarnings("unchecked")
  private static void sayWho(Map<String, Object> row, TenantScope scope) {
    Caller caller = Caller.ifAny().orElse(null);
    UUID actor = scope.actor() != null || caller == null ? scope.actor() : caller.scope().actor();
    String kind = actor == null ? "SYSTEM" : "USER";
    String address = null;
    if (caller != null) {
      Map<String, Object> detail = (Map<String, Object>) row.get("detail");
      address = caller.address();
      if (caller.isService()) {
        kind = actor == null ? "SERVICE" : kind;
        detail.put("client", caller.name());
      } else {
        kind = "USER";
        detail.put("acting_roles", caller.roles().stream().sorted().toList());
      }
    }
    row.put("actor_id", AuditRow.text(actor));
    row.put("actor_kind", kind);
    row.put("source_ip", AuditRow.address(address));
  }

  private Message event(Map<String, Object> row) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("service", service);
    payload.put("seq", row.get("seq"));
    payload.put("at", row.get("at"));
    payload.put("actorId", row.get("actor_id"));
    payload.put("action", row.get("action"));
    payload.put("entityType", row.get("entity_type"));
    payload.put("entityId", row.get("entity_id"));
    payload.put("practiceId", row.get("practice_id"));
    payload.put("outcome", row.get("outcome"));
    payload.put("hash", row.get("hash"));
    payload.values().removeIf(Objects::isNull);
    return new Message(TOPIC, "AuditRecorded", service, null, payload);
  }

  private static String hex(byte[] bytes) {
    return HexFormat.of().formatHex(bytes);
  }
}
