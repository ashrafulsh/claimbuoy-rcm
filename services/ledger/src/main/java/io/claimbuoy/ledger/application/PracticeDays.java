package io.claimbuoy.ledger.application;

import java.time.ZoneId;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface PracticeDays {

  Map<UUID, ZoneId> zones(Collection<UUID> practices);
}
