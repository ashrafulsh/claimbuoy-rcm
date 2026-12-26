package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalStore.Dated;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

public interface MoneyEvents {

  void posted(Map<UUID, Dated> entries);

  void periodClosed(UUID practice, LocalDate month);

  void periodReopened(UUID practice, LocalDate month);
}
