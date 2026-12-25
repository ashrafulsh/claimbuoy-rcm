package io.claimbuoy.billing.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CodeSet(
    UUID id,
    Kind kind,
    String name,
    String version,
    Days effective,
    String source,
    String attestedBy,
    Instant attestedAt,
    Status status,
    long rows,
    List<BadRow> badRows) {

  public enum Kind {
    PROCEDURE,
    MODIFIER,
    DIAGNOSIS,
    ADJUSTMENT_REASON,
    REMARK,
    CLAIM_STATUS_CATEGORY,
    CLAIM_STATUS,
    SERVICE_TYPE,
    PLACE_OF_SERVICE,
    AUTH_REASON,
    PAIR_EDIT,
    UNIT_EDIT;

    public boolean isListOfCodes() {
      return this != PAIR_EDIT && this != UNIT_EDIT;
    }
  }

  public enum Status {
    UPLOADED,
    CHECKED,
    ACTIVE,
    RETIRED,
    REFUSED
  }

  public record BadRow(Long line, String detail) {}

  public CodeSet {
    badRows = List.copyOf(badRows);
  }
}
