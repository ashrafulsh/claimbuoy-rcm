package io.claimbuoy.platform.messaging;

import java.util.Objects;
import java.util.UUID;

public record Message(String destination, String type, UUID entity, UUID practice, Object payload) {

  public Message {
    Objects.requireNonNull(destination);
    Objects.requireNonNull(type);
    Objects.requireNonNull(entity);
    Objects.requireNonNull(payload);
  }
}
