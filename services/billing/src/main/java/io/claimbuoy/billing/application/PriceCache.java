package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.pricing.Fee;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

public interface PriceCache {

  List<Fee> of(
      UUID contract, int version, Set<String> codes, Function<Set<String>, List<Fee>> stored);
}
