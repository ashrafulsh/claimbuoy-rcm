package io.claimbuoy.billing.domain;

import java.util.List;
import java.util.UUID;

public record FeeSchedule(
    UUID id,
    UUID payerId,
    String payerName,
    UUID practiceId,
    String practiceName,
    String name,
    String version,
    Days effective,
    Status status,
    long rows,
    List<BadRow> badRows) {

  public static final String PRICE_LIST = "CHARGEMASTER";

  public enum Status {
    UPLOADED,
    CHECKED,
    ACTIVE,
    REFUSED
  }

  public FeeSchedule {
    badRows = List.copyOf(badRows);
  }
}
