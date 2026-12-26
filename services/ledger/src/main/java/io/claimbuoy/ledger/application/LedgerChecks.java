package io.claimbuoy.ledger.application;

import io.claimbuoy.platform.audit.NotAudited;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.transaction.annotation.Transactional;

public class LedgerChecks {

  private static final Duration KEPT = Duration.ofDays(90);

  private final LedgerCheckStore store;

  public LedgerChecks(LedgerCheckStore store) {
    this.store = store;
  }

  @NotAudited(because = "A schedule. The result is a row of its own.")
  @Transactional
  public BigDecimal check() {
    BigDecimal difference = store.compare();
    store.keep(difference, KEPT);
    return difference;
  }
}
