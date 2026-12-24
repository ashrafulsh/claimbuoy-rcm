package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Tier;
import java.util.EnumSet;
import java.util.Set;

public record CheckedTiers(Set<Tier> expected) {

  public static CheckedTiers withSearch(boolean search) {
    return new CheckedTiers(
        search ? EnumSet.allOf(Tier.class) : EnumSet.complementOf(EnumSet.of(Tier.SEARCH)));
  }
}
