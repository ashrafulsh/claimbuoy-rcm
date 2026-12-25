package io.claimbuoy.billing.domain;

import java.util.UUID;

public record Payer(
    UUID id,
    String electronicId,
    String name,
    Kind kind,
    String claimFilingIndicator,
    boolean supportsAttachments,
    Status status,
    int version) {

  public enum Kind {
    COMMERCIAL,
    GOVERNMENT
  }

  public enum Status {
    ACTIVE,
    INACTIVE
  }
}
