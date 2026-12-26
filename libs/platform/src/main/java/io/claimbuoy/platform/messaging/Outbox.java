package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public final class Outbox {

  public static final String INSERT_EVENTS =
      """
      insert into outbox
        (id, tenant_id, channel, destination, msg_key, type, headers, payload, created_at)
      select (item ->> 'id')::uuid, (item ->> 'tenant')::uuid, item ->> 'channel',
             item ->> 'destination', item ->> 'key', item ->> 'type', item -> 'headers',
             item -> 'payload', (item ->> 'at')::timestamptz
        from jsonb_array_elements(?::jsonb) with ordinality as messages (item, place)
       order by place
      """;

  static final String PRIORITY = "priority";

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
    if (!messages.isEmpty()) {
      database.update(INSERT_EVENTS, rows(channel, TenantContext.require(), messages));
    }
  }

  public String events(TenantScope scope, List<Message> events) {
    return rows(KafkaBroker.CHANNEL, scope, events);
  }

  private String rows(String channel, TenantScope scope, List<Message> messages) {
    Instant now = clock.instant();
    String trace = traces.current();
    ArrayNode rows = Event.JSON.createArrayNode();
    for (Message message : messages) {
      Event event = event(message, scope, now, trace);
      event.requireKnown(message.destination(), typesOf(channel, message.destination()));
      ObjectNode row =
          rows.addObject()
              .put("id", event.eventId().toString())
              .put("tenant", scope.tenant().toString())
              .put("channel", channel)
              .put("destination", message.destination())
              .put("key", scope.tenant() + ":" + message.entity())
              .put("type", message.type())
              .put("at", now.toString());
      ObjectNode headers = row.putObject("headers");
      if (trace != null) {
        headers.put(Traces.HEADER, trace);
      }
      if (message.priority() > 0) {
        headers.put(PRIORITY, message.priority());
      }
      row.set("payload", Event.JSON.valueToTree(event));
    }
    return Event.JSON.writeValueAsString(rows);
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
    requireWriter(List.of(queue.writer(), queue.reader()).contains(service), destination);
    return queue.types();
  }

  private void requireWriter(boolean writes, String destination) {
    if (!writes) {
      throw new IllegalArgumentException(service + " does not write to " + destination);
    }
  }
}
