package io.claimbuoy.ledger.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PeriodStore {

  record Kept(
      UUID id,
      UUID practice,
      LocalDate month,
      boolean isClosed,
      Instant closedAt,
      String reopenReason,
      int version) {}

  List<Kept> page(UUID practice, LocalDate before, int most);

  Optional<Kept> find(UUID id);

  boolean close(UUID id, int version, UUID actor);

  boolean hasOpenExceptions(UUID practice, LocalDate month);

  boolean reopen(UUID id, int version, String reason, UUID actor);
}
