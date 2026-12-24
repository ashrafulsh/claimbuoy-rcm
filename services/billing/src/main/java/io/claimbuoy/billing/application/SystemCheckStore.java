package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.SystemCheck;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface SystemCheckStore {

  UUID add(SystemCheck check);

  Optional<SystemCheck> find(UUID id);

  Optional<SystemCheck> findForUpdate(UUID id);

  void save(UUID id, SystemCheck check, Instant now);

  int failStartedBefore(Instant limit, Instant now);
}
