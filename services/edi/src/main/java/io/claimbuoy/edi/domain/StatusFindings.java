package io.claimbuoy.edi.domain;

import io.claimbuoy.edi.domain.Findings.Trouble;
import java.time.LocalDate;
import java.util.List;

public record StatusFindings(
    State state,
    Trouble trouble,
    String payerClaimNumber,
    LocalDate date,
    Long paidCents,
    List<Reading.ClaimStatus> statuses) {

  public enum State {
    ANSWERED,
    UNCLEAR,
    FAILED
  }

  public StatusFindings {
    statuses = List.copyOf(statuses);
  }

  public static StatusFindings unclear() {
    return new StatusFindings(State.UNCLEAR, null, null, null, null, List.of());
  }

  public static StatusFindings failed(Trouble trouble) {
    return new StatusFindings(State.FAILED, trouble, null, null, null, List.of());
  }
}
