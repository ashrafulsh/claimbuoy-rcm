package io.claimbuoy.ledger.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface PracticeDays {

  Map<UUID, ZoneId> zones(Collection<UUID> practices);

  default Optional<LocalDate> today(UUID practice, Instant now) {
    return Optional.ofNullable(zones(List.of(practice)).get(practice))
        .map(zone -> LocalDate.ofInstant(now, zone));
  }
}
