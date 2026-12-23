package io.claimbuoy.fixture.domain;

import java.time.Clock;
import java.time.Instant;

public record CleanDomain(long amountCents) {

  public Instant at(Clock clock) {
    return Instant.now(clock);
  }
}
