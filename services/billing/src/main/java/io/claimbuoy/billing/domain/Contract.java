package io.claimbuoy.billing.domain;

import io.claimbuoy.billing.domain.pricing.PriceTerms;
import java.util.Map;
import java.util.UUID;

public record Contract(Head head, PriceTerms terms, Map<UUID, String> scheduleNames) {

  public enum Status {
    DRAFT,
    ACTIVE,
    ENDED
  }

  public record Head(
      UUID id,
      UUID practiceId,
      String practiceCode,
      UUID payerId,
      String payerName,
      String name,
      int version,
      Days effective,
      Status status,
      int revision) {}

  public Contract {
    scheduleNames = Map.copyOf(scheduleNames);
  }
}
