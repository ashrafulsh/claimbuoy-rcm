package io.claimbuoy.edi.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Remittance(
    UUID id,
    UUID practiceId,
    UUID payerId,
    UUID rawFileId,
    int place,
    String payerName,
    String payerCode,
    String payeeName,
    String payeeNpi,
    String trace,
    LocalDate paymentDate,
    String method,
    long totalCents,
    long claimsCents,
    long providerCents,
    int claimCount,
    int heldCount,
    State state,
    RemitIssue.Code reason,
    UUID twinId,
    int releasePosition,
    Instant receivedAt,
    Instant stateAt) {

  public enum State {
    READING,
    CHECKED,
    HELD,
    DUPLICATE_SUSPECT,
    RELEASED,
    DISCARDED
  }

  public record ProviderAdjustment(
      UUID id, String reason, String reference, LocalDate fiscalPeriodEnd, long amountCents) {}

  public record Detail(
      Remittance remittance,
      List<ProviderAdjustment> providerAdjustments,
      List<RemitIssue> issues) {
    public Detail {
      providerAdjustments = List.copyOf(providerAdjustments);
      issues = List.copyOf(issues);
    }
  }

  public record Twin(Remittance remittance, int sameClaims) {}

  public boolean needsAnOwner() {
    return state == State.HELD
        && (reason == RemitIssue.Code.PAYEE_UNKNOWN || reason == RemitIssue.Code.PAYER_UNKNOWN);
  }
}
