package io.claimbuoy.billing.application;

import java.util.UUID;

public interface CheckAnnouncer {

  void announce(UUID checkId);

  void rememberLast(UUID checkId);
}
