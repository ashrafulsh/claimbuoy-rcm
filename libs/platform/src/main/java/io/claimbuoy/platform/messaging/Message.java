package io.claimbuoy.platform.messaging;

import java.util.Objects;
import java.util.UUID;

public record Message(
    String destination, String type, String entity, UUID practice, Object payload, int priority) {

  public Message {
    Objects.requireNonNull(destination);
    Objects.requireNonNull(type);
    Objects.requireNonNull(entity);
    Objects.requireNonNull(payload);
  }

  public Message(String destination, String type, String entity, UUID practice, Object payload) {
    this(destination, type, entity, practice, payload, 0);
  }

  public Message(String destination, String type, UUID entity, UUID practice, Object payload) {
    this(destination, type, entity.toString(), practice, payload);
  }

  public Message withPriority(int wanted) {
    return new Message(destination, type, entity, practice, payload, wanted);
  }
}
