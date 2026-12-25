package io.claimbuoy.billing.domain.pricing;

import java.math.BigDecimal;
import java.util.UUID;

public sealed interface Method {

  record FeeSchedule(UUID schedule, BigDecimal percent) implements Method {}

  record PercentOfCharge(BigDecimal percent) implements Method {}

  record Flat(long cents) implements Method {}
}
