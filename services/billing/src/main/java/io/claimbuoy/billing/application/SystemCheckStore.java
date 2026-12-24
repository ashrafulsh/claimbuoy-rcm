package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.SystemCheck;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface SystemCheckStore {

  UUID add(SystemCheck check);

  Optional<SystemCheck> find(UUID id);

  Map<UUID, SystemCheck> findForUpdate(Set<UUID> ids);

  void save(Map<UUID, SystemCheck> checks, Instant now);

  int failStartedBefore(Instant limit, Instant now);
}
