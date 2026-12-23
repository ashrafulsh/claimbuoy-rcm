package io.claimbuoy.fixture.config;

import java.time.Clock;

public final class ConfigurationMakingTheClock {

  public Clock clock() {
    return Clock.systemUTC();
  }
}
