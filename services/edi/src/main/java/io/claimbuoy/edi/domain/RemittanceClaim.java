package io.claimbuoy.edi.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record RemittanceClaim(
    UUID remittanceId,
    UUID practiceId,
    int position,
    String pcn,
    String payerClaimNumber,
    String status,
    long chargeCents,
    long paidCents,
    long patientCents,
    LocalDate serviceFrom,
    boolean held,
    List<Issue> issues,
    List<Adjustment> adjustments,
    List<Line> lines) {

  public record Issue(String code, Integer line, Long expectedCents, Long foundCents) {}

  public record Adjustment(String group, String reason, long amountCents, BigDecimal quantity) {}

  public record Line(
      int lineNumber,
      String lineRef,
      String code,
      List<String> modifiers,
      LocalDate serviceDate,
      long chargeCents,
      long paidCents,
      BigDecimal units,
      List<String> remarks,
      List<Adjustment> adjustments) {
    public Line {
      modifiers = List.copyOf(modifiers);
      remarks = List.copyOf(remarks);
      adjustments = List.copyOf(adjustments);
    }
  }

  public RemittanceClaim {
    issues = List.copyOf(issues);
    adjustments = List.copyOf(adjustments);
    lines = List.copyOf(lines);
  }
}
