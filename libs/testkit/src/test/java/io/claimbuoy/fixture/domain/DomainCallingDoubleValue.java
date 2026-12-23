package io.claimbuoy.fixture.domain;

import java.math.BigDecimal;

public final class DomainCallingDoubleValue {

  public long wrongCents(BigDecimal amount) {
    return (long) (amount.doubleValue() * 100);
  }
}
