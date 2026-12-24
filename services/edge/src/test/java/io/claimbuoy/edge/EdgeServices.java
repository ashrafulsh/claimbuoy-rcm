package io.claimbuoy.edge;

import static io.claimbuoy.testkit.LocalService.IDENTITY;
import static io.claimbuoy.testkit.LocalService.REDIS;

import io.claimbuoy.testkit.LocalServices;

public final class EdgeServices extends LocalServices {

  public EdgeServices() {
    super(REDIS, IDENTITY);
  }
}
