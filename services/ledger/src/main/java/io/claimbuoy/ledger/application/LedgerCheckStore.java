package io.claimbuoy.ledger.application;

import java.math.BigDecimal;
import java.time.Duration;

public interface LedgerCheckStore {

  BigDecimal compare();

  void keep(BigDecimal difference, Duration kept);
}
