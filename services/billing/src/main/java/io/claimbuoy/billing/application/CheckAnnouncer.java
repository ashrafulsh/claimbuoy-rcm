package io.claimbuoy.billing.application;

import java.util.UUID;

public interface CheckAnnouncer {

  void announceOnKafka(UUID checkId);

  void askPartner(UUID checkId);

  void rememberLast(UUID checkId);
}
