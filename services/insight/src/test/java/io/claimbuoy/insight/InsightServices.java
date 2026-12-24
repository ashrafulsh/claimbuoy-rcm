package io.claimbuoy.insight;

import static io.claimbuoy.testkit.LocalService.KAFKA;
import static io.claimbuoy.testkit.LocalService.POSTGRES;
import static io.claimbuoy.testkit.LocalService.RABBIT;
import static io.claimbuoy.testkit.LocalService.SEARCH;

import io.claimbuoy.testkit.LocalServices;

public final class InsightServices extends LocalServices {

  public InsightServices() {
    super(POSTGRES, KAFKA, RABBIT, SEARCH);
  }
}
