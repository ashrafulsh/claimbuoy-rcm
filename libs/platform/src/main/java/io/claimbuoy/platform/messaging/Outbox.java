package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

public final class Outbox {

  private static final String INSERT =
      """
      insert into outbox
        (id, tenant_id, channel, destination, msg_key, type, headers, payload, created_at)
      values (?, ?, ?, ?, ?, ?, jsonb_strip_nulls(jsonb_build_object('traceparent', ?::text)),
              ?::jsonb, ?)
      """;

  private final JdbcTemplate database;
  private final Catalogue catalogue;
  private final String service;
  private final Traces traces;
  private final Clock clock;

  Outbox(JdbcTemplate database, Catalogue catalogue, String service, Traces traces, Clock clock) {
    this.database = database;
    this.catalogue = catalogue;
    this.service = service;
    this.traces = traces;
    this.clock = clock;
  }

  public void publish(List<Message> events) {
    write(KafkaBroker.CHANNEL, events);
  }

  public void enqueue(List<Message> jobs) {
    write(RabbitBroker.CHANNEL, jobs);
  }

  private void write(String channel, List<Message> messages) {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("a message is written in the transaction of its change");
    }
    TenantScope scope = TenantContext.require();
    Instant now = clock.instant();
    String trace = traces.current();
    List<Object[]> rows = new ArrayList<>(messages.size());
    for (Message message : messages) {
      Event event = event(message, scope, now, trace);
      event.requireKnown(message.destination(), typesOf(channel, message.destination()));
      rows.add(
          new Object[] {
            event.eventId(),
            scope.tenant(),
            channel,
            message.destination(),
            scope.tenant() + ":" + message.entity(),
            message.type(),
            trace,
            Event.JSON.writeValueAsString(event),
            Timestamp.from(now)
          });
    }
    database.batchUpdate(INSERT, rows);
  }

  private static Event event(Message message, TenantScope scope, Instant now, String trace) {
    return new Event(
        UUID.randomUUID(),
        message.type(),
        Event.VERSION,
        now,
        scope.tenant(),
        message.practice(),
        scope.actor(),
        trace,
        Event.JSON.<JsonNode>valueToTree(message.payload()));
  }

  private Set<String> typesOf(String channel, String destination) {
    if (channel.equals(KafkaBroker.CHANNEL)) {
      Catalogue.Topic topic = catalogue.topic(destination);
      requireWriter(topic.writers().contains(service), destination);
      return topic.types();
    }
    Catalogue.Queue queue = catalogue.queue(destination);
    requireWriter(queue.writer().equals(service), destination);
    return queue.types();
  }

  private void requireWriter(boolean writes, String destination) {
    if (!writes) {
      throw new IllegalArgumentException(service + " does not write to " + destination);
    }
  }
}
