package io.claimbuoy.platform.crypto;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;

public final class UnreadableValue extends RuntimeException {

  UnreadableValue(String why) {
    super(why);
    counted().increment();
  }

  static Counter counted() {
    return Metrics.counter("cb.sealed.unreadable");
  }
}
