package io.claimbuoy.fixture.application;

import java.time.Clock;

public final class ApplicationMakingItsOwnClock {

  public Clock clock() {
    return Clock.systemUTC();
  }
}
