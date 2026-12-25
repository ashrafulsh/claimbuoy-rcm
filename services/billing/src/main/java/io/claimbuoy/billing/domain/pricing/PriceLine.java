package io.claimbuoy.billing.domain.pricing;

import java.util.List;

public record PriceLine(
    int number, String code, List<String> modifiers, String place, int units, long chargeCents) {

  public static final int MOST_UNITS = 9_999;
  public static final long MOST_CENTS = 9_999_999_999L;

  public PriceLine {
    modifiers = List.copyOf(modifiers);
    if (units < 1 || units > MOST_UNITS || chargeCents < 0 || chargeCents > MOST_CENTS) {
      throw new IllegalArgumentException("units or charge are out of range");
    }
  }
}
