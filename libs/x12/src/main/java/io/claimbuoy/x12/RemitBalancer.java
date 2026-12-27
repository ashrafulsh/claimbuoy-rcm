package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.Adjustment;
import io.claimbuoy.x12.X12Event.ProviderAdjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitLine;
import java.util.ArrayList;
import java.util.List;

public final class RemitBalancer {
  private RemitBalancer() {}

  public static List<BalanceIssue> check(RemitClaim claim) {
    List<BalanceIssue> issues = new ArrayList<>();
    long adjusted = sum(claim.adjustments());
    for (int i = 0; i < claim.lines().size(); i++) {
      RemitLine line = claim.lines().get(i);
      long lineAdjusted = sum(line.adjustments());
      adjusted += lineAdjusted;
      add(
          issues,
          BalanceIssue.Level.LINE,
          Integer.toString(i + 1),
          line.chargeCents() - lineAdjusted,
          line.paidCents());
    }
    add(
        issues,
        BalanceIssue.Level.CLAIM,
        claim.patientControlNumber(),
        claim.chargeCents() - adjusted,
        claim.paidCents());
    return issues;
  }

  public static List<BalanceIssue> checkTotals(
      String trace, long paidCents, long claimsPaidCents, List<ProviderAdjustment> entries) {
    List<BalanceIssue> issues = new ArrayList<>();
    long adjusted = entries.stream().mapToLong(ProviderAdjustment::cents).sum();
    add(issues, BalanceIssue.Level.TRANSACTION, trace, claimsPaidCents - adjusted, paidCents);
    return issues;
  }

  public static List<BalanceIssue> checkCharges(Claim claim) {
    List<BalanceIssue> issues = new ArrayList<>();
    long lines = claim.lines().stream().mapToLong(Claim.Line::chargeCents).sum();
    add(issues, BalanceIssue.Level.CHARGE, claim.patientControlNumber(), lines, claim.totalCents());
    return issues;
  }

  public static List<BalanceIssue> checkCharges(RemitClaim claim) {
    List<BalanceIssue> issues = new ArrayList<>();
    if (!claim.lines().isEmpty()) {
      long lines = claim.lines().stream().mapToLong(RemitLine::chargeCents).sum();
      add(
          issues,
          BalanceIssue.Level.CHARGE,
          claim.patientControlNumber(),
          lines,
          claim.chargeCents());
    }
    return issues;
  }

  private static long sum(List<Adjustment> adjustments) {
    return adjustments.stream().mapToLong(Adjustment::cents).sum();
  }

  private static void add(
      List<BalanceIssue> issues,
      BalanceIssue.Level level,
      String reference,
      long expected,
      long found) {
    if (expected != found) {
      issues.add(new BalanceIssue(level, reference, expected, found));
    }
  }
}
