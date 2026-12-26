package io.claimbuoy.edi.domain;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record RawFile(
    UUID id,
    UUID partnerId,
    String partnerName,
    Direction direction,
    String name,
    String sha256,
    long size,
    State state,
    Reason reason,
    Set<Reason> waived,
    int issueCount,
    UUID duplicateOf,
    Integer controlNumber,
    Instant receivedAt,
    Instant confirmedAt,
    Instant processedAt) {

  public RawFile {
    waived = Set.copyOf(waived);
  }

  public enum Direction {
    IN,
    OUT
  }

  public enum State {
    RECEIVED,
    PROCESSING,
    PROCESSED,
    PROCESSED_WITH_ISSUES,
    QUARANTINED,
    DUPLICATE_FILE,
    PREPARED,
    SENT,
    UNKNOWN
  }

  public enum Reason {
    CONTROL_NUMBER_REUSED,
    UNREADABLE,
    WRONG_PARTNER,
    TOO_LARGE,
    TOO_MANY_PARTS,
    PROCESSING_FAILED,
    REFUSED_BY_PARTNER,
    WITHDRAWN;

    public boolean isForAPerson() {
      return switch (this) {
        case TOO_LARGE, TOO_MANY_PARTS, REFUSED_BY_PARTNER, WITHDRAWN -> false;
        default -> true;
      };
    }
  }
}
