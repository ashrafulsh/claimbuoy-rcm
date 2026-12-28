package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.DepositStore.Pair;
import io.claimbuoy.ledger.application.JournalStore.Dated;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface MoneyEvents {

  void posted(Map<UUID, Dated> entries);

  void matched(List<Pair> pairs);

  void periodClosed(UUID practice, LocalDate month);

  void periodReopened(UUID practice, LocalDate month);
}
