package io.claimbuoy.edi.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Partner(
    UUID id, Details details, Instant lastContactAt, String trouble, int version) {

  public enum Status {
    ACTIVE,
    INACTIVE
  }

  public record Details(
      String name,
      List<UUID> payerIds,
      String senderId,
      String receiverId,
      String address,
      int pollSeconds,
      Status status) {
    public Details {
      payerIds = payerIds == null ? List.of() : List.copyOf(payerIds);
    }
  }
}
