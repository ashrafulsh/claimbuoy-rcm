package io.claimbuoy.billing.domain.pricing;

import java.util.List;
import java.util.UUID;

public record PriceList(UUID id, List<Fee> fees) {

  public PriceList {
    fees = List.copyOf(fees);
  }

  public static PriceList none() {
    return new PriceList(null, List.of());
  }

  public Long cents(String code, List<String> modifiers, String place, int units) {
    return Fee.mostExact(fees, id, new PriceLine(1, code, modifiers, place, units, 0))
        .map(fee -> Math.multiplyExact(fee.cents(), units))
        .orElse(null);
  }
}
