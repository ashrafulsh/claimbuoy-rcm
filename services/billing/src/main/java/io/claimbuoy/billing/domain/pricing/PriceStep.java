package io.claimbuoy.billing.domain.pricing;

import java.util.List;

public record PriceStep(Kind kind, List<String> inputs, String result) {

  public enum Kind {
    CONTRACT,
    TERM,
    FEE,
    BASE,
    REDUCTION,
    ROUNDED,
    CHARGE
  }

  public PriceStep {
    inputs = List.copyOf(inputs);
  }
}
