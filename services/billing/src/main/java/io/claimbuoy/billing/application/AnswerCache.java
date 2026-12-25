package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.EligibilityCheck;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface AnswerCache {

  Optional<UUID> of(UUID coverage, String serviceType, LocalDate onDate);

  void keep(EligibilityCheck check, Duration time);
}
