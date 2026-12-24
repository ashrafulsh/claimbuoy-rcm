package io.claimbuoy.billing;

import static io.claimbuoy.testkit.LocalService.IDENTITY;
import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;
import static io.claimbuoy.testkit.LocalService.REDIS;

import io.claimbuoy.testkit.LocalServices;

public final class BillingServices extends LocalServices {

  public BillingServices() {
    super(POSTGRES, KAFKA, RABBIT, REDIS, IDENTITY);
  }
}
