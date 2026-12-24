package io.claimbuoy.platform.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public record Event(
    UUID eventId,
    String eventType,
    int schemaVersion,
    Instant occurredAt,
    UUID tenantId,
    UUID practiceId,
    UUID actorId,
    String traceparent,
    JsonNode payload) {

  static final int VERSION = 1;
  static final String CHECKS = "cb.platform.";
  static final String AUDIT = "cb.audit.entry.v1";
  static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .changeDefaultPropertyInclusion(
              unused ->
                  JsonInclude.Value.construct(
                      JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
          .build();

  public <T> T payload(Class<T> type) {
    try {
      return JSON.treeToValue(payload, type);
    } catch (JacksonException unreadable) {
      throw new MessageRefused("The payload of " + eventType + " cannot be read.");
    }
  }

  static Event read(String text) {
    Event event;
    try {
      event = text == null ? null : JSON.readValue(text, Event.class);
    } catch (JacksonException unreadable) {
      throw new MessageRefused("The message is not an event.");
    }
    if (event == null
        || event.eventId == null
        || event.eventType == null
        || event.occurredAt == null
        || event.tenantId == null
        || event.payload == null) {
      throw new MessageRefused("The event has no complete head.");
    }
    return event;
  }

  void requireKnown(String destination, Set<String> types) {
    if (schemaVersion != VERSION) {
      throw new MessageRefused("The schema version " + schemaVersion + " is not known.");
    }
    if (!types.contains(eventType)) {
      throw new MessageRefused("This type does not belong to " + destination + ".");
    }
    if (!destination.equals(AUDIT)
        && tenantId.equals(TenantScope.SYSTEM) != destination.startsWith(CHECKS)) {
      throw new MessageRefused("This tenant does not belong to " + destination + ".");
    }
  }

  TenantScope scope() {
    return tenantId.equals(TenantScope.SYSTEM)
        ? TenantScope.system(actorId)
        : new TenantScope(tenantId, actorId, true, Set.of());
  }
}
