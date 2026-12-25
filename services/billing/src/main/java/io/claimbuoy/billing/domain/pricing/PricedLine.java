package io.claimbuoy.billing.domain.pricing;

import java.util.List;

public record PricedLine(int number, Long expectedCents, NoPrice reason, List<PriceStep> steps) {

  public enum NoPrice {
    NO_CONTRACT,
    NO_TERM,
    NO_FEE
  }

  public PricedLine {
    steps = List.copyOf(steps);
    if ((expectedCents == null) == (reason == null)) {
      throw new IllegalArgumentException("a line has a price or a reason why it has none");
    }
  }
}
