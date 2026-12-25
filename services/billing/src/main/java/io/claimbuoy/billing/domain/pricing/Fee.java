package io.claimbuoy.billing.domain.pricing;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public record Fee(UUID schedule, String code, String modifier, String place, long cents) {

  static Optional<Fee> mostExact(List<Fee> fees, UUID schedule, PriceLine line) {
    return fees.stream()
        .filter(fee -> fee.schedule.equals(schedule) && fee.code.equals(line.code()))
        .filter(fee -> fee.modifier.isEmpty() || line.modifiers().contains(fee.modifier))
        .filter(fee -> fee.place.isEmpty() || fee.place.equals(line.place()))
        .min(
            Comparator.<Fee>comparingInt(fee -> fee.modifier.isEmpty() ? 1 : 0)
                .thenComparingInt(fee -> fee.place.isEmpty() ? 1 : 0)
                .thenComparingInt(fee -> line.modifiers().indexOf(fee.modifier)));
  }
}
