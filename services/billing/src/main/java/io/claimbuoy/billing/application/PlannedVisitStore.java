package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.PlannedVisit;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PlannedVisitStore {

  record Place(int place, String number, UUID visit) {}

  UUID add(Coverage coverage, LocalDate day);

  Optional<UUID> remove(UUID id);

  PlannedVisit.Loaded load(List<PlannedVisit.Row> rows);

  List<PlannedVisit> on(UUID practice, LocalDate day, Place after, int most);

  int removeBefore(LocalDate day);
}
