package io.claimbuoy.ledger;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;

import io.claimbuoy.testkit.LocalServices;

public final class LedgerServices extends LocalServices {

  public LedgerServices() {
    super(POSTGRES, KAFKA, RABBIT);
  }
}
