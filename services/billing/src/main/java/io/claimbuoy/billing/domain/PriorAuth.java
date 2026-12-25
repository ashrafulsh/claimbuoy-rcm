package io.claimbuoy.billing.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;

public final class PriorAuth {

  public enum State {
    DRAFT,
    SENT,
    PENDED,
    APPROVED,
    PARTIAL,
    DENIED,
    FAILED,
    EXPIRED,
    USED_UP,
    CANCELLED;

    public boolean canBecome(State next) {
      return switch (this) {
        case DRAFT -> next == SENT;
        case SENT -> Set.of(APPROVED, PARTIAL, DENIED, PENDED, FAILED).contains(next);
        case PENDED -> Set.of(APPROVED, PARTIAL, DENIED).contains(next);
        case APPROVED, PARTIAL -> Set.of(EXPIRED, USED_UP, CANCELLED).contains(next);
        case DENIED, FAILED, EXPIRED, USED_UP, CANCELLED -> false;
      };
    }
  }

  public enum Urgency {
    URGENT,
    STANDARD;

    public Instant due(Instant sent, Integer urgentHours, Integer standardDays) {
      if (this == URGENT) {
        return urgentHours == null ? null : sent.plus(Duration.ofHours(urgentHours));
      }
      return standardDays == null ? null : sent.plus(Duration.ofDays(standardDays));
    }
  }

  private PriorAuth() {}
}
