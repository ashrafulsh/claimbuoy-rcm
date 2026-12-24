package io.claimbuoy.billing.application;

import java.util.UUID;

public interface GrantsCache {

  void forget(UUID tenant, UUID subject);
}
