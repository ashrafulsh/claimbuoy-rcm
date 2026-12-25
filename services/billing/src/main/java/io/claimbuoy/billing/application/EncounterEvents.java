package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Encounter;
import java.util.List;

public interface EncounterEvents {

  void finalized(Encounter encounter, List<Coverage> coverages, Long estimateCents);

  void voided(Encounter encounter);
}
