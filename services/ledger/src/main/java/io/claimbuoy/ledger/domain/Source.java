package io.claimbuoy.ledger.domain;

import java.util.Objects;
import java.util.UUID;

public record Source(SourceType type, UUID id, int attempt) {

  public Source {
    Objects.requireNonNull(type);
    Objects.requireNonNull(id);
    if (attempt < 1) {
      throw new IllegalArgumentException("An attempt counts from 1.");
    }
  }
}
