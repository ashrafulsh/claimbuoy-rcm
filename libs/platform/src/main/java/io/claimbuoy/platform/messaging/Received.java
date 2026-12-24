package io.claimbuoy.platform.messaging;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;

record Received(
    ConsumerRecord<String, String> record, Event event, String type, MessageRefused refused) {

  private static final int LONGEST_KEY = 200;

  static Received of(ConsumerRecord<String, String> record, Catalogue catalogue) {
    Catalogue.Topic topic = catalogue.topic(record.topic());
    Event event = null;
    MessageRefused refusal = null;
    try {
      event = Event.read(record.value());
      check(event, record, topic);
    } catch (MessageRefused refused) {
      refusal = refused;
    }
    String type =
        event != null && topic.types().contains(event.eventType()) ? event.eventType() : null;
    return new Received(record, event, type, refusal);
  }

  static Event again(ConsumerRecord<String, String> letter, Catalogue.Topic topic, UUID wanted) {
    Event event = Event.read(letter.value());
    check(event, letter, topic);
    if (!event.eventId().equals(wanted)
        || !event.tenantId().equals(TenantContext.require().tenant())) {
      throw new MessageRefused("The dead letter topic holds another event at this place.");
    }
    return event;
  }

  private static void check(
      Event event, ConsumerRecord<String, String> record, Catalogue.Topic topic) {
    event.requireKnown(topic.name(), topic.types());
    if (record.key() == null || !record.key().startsWith(event.tenantId() + ":")) {
      throw new MessageRefused("The key does not belong to the tenant of the event.");
    }
  }

  TopicPartition partition() {
    return new TopicPartition(record.topic(), record.partition());
  }

  UUID id() {
    return event == null ? UUID.nameUUIDFromBytes(place().getBytes(UTF_8)) : event.eventId();
  }

  String key() {
    String key = record.key();
    return key == null
            || key.length() > LONGEST_KEY
            || key.chars().anyMatch(Character::isISOControl)
        ? place()
        : key;
  }

  TenantScope scope() {
    return event == null || event.tenantId().equals(TenantScope.SYSTEM)
        ? TenantScope.system(null)
        : TenantScope.wholeTenant(event.tenantId());
  }

  String place() {
    return record.topic() + "-" + record.partition() + "@" + record.offset();
  }
}
