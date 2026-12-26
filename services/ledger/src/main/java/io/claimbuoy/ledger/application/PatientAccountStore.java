package io.claimbuoy.ledger.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface PatientAccountStore {

  void keepNewest(List<PatientAccount> accounts);

  Map<UUID, UUID> idsOf(Collection<UUID> patients);
}
