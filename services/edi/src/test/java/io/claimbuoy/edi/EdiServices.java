package io.claimbuoy.edi;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;

import io.claimbuoy.testkit.LocalServices;

public final class EdiServices extends LocalServices {

  public EdiServices() {
    super(POSTGRES, KAFKA, RABBIT);
  }
}
