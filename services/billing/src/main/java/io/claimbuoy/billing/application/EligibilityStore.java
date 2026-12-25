package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.State;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface EligibilityStore {

  record Night(UUID practice, LocalDate today) {}

  Optional<EligibilityCheck> open(
      Coverage coverage, String serviceType, LocalDate onDate, Instant now);

  Optional<EligibilityCheck> alreadyOpen(UUID coverage, String serviceType, LocalDate onDate);

  Optional<EligibilityCheck> newest(UUID coverage, String serviceType, LocalDate onDate);

  Optional<EligibilityCheck> find(UUID id);

  List<EligibilityCheck> ofCoverage(UUID coverage, UUID before, int most);

  Optional<EligibilityCheck> queue(UUID id);

  List<EligibilityCheck> queueSilentOnes(
      Instant askedBefore, Instant queuedBefore, Instant now, int most);

  int giveUp(Instant askedBefore, Instant now);

  List<State> answer(Map<UUID, Findings> answers, Instant now);

  List<EligibilityCheck> beginNight(
      List<Night> practices, String serviceType, int mostOfOnePayer, Instant now);
}
