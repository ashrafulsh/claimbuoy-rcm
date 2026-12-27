package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.edi.domain.RemitIssue.Code;
import io.claimbuoy.edi.domain.RemitIssue.Level;
import io.claimbuoy.x12.BalanceIssue;
import io.claimbuoy.x12.RemitBalancer;
import io.claimbuoy.x12.X12Event.Adjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitLine;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public final class RemitCheck {

  static final int MOST_LINES = 200;
  static final int MOST_ADJUSTMENTS = 1000;
  static final int MOST_PROVIDER_ENTRIES = 2000;

  private static final String REVERSAL = "22";

  private RemitCheck() {}

  public record Original(UUID reversal, long patientCents, List<Line> lines) {

    public record Line(int number, String ref, long patientCents) {}

    public Original {
      lines = List.copyOf(lines);
    }

    long patientPart(int number, String ref) {
      return lines.stream()
          .filter(line -> !ref.isEmpty() && ref.equals(line.ref()))
          .findFirst()
          .or(() -> lines.stream().filter(line -> line.number() == number).findFirst())
          .map(Line::patientCents)
          .orElse(0L);
    }
  }

  static List<RemitIssue> claim(RemitClaim claim) {
    if (claim.lines().size() > MOST_LINES) {
      return List.of(tooMany(Level.CLAIM, Code.TOO_MANY_LINES, MOST_LINES, claim.lines().size()));
    }
    int adjustments =
        claim.adjustments().size()
            + claim.lines().stream().mapToInt(line -> line.adjustments().size()).sum();
    if (adjustments > MOST_ADJUSTMENTS) {
      return List.of(
          tooMany(Level.CLAIM, Code.TOO_MANY_ADJUSTMENTS, MOST_ADJUSTMENTS, adjustments));
    }
    return Stream.concat(
            RemitBalancer.check(claim).stream(), RemitBalancer.checkCharges(claim).stream())
        .map(RemitCheck::issue)
        .toList();
  }

  static boolean isTooLong(List<RemitIssue> issues) {
    return issues.stream()
        .anyMatch(
            issue ->
                issue.code() == Code.TOO_MANY_LINES || issue.code() == Code.TOO_MANY_ADJUSTMENTS);
  }

  static RemitClaim totalsOf(RemitClaim claim) {
    return new RemitClaim(
        claim.position(),
        claim.patientControlNumber(),
        claim.status(),
        claim.chargeCents(),
        claim.paidCents(),
        claim.patientCents(),
        claim.payerClaimNumber(),
        claim.frequency(),
        claim.patientLastName(),
        claim.patientFirstName(),
        claim.memberId(),
        List.of(),
        List.of());
  }

  static boolean mayOmitThePatientPart(RemitClaim claim, List<RemitIssue> issues) {
    return claim.status().equals(REVERSAL)
        && issues.stream()
            .anyMatch(
                issue ->
                    issue.code() == Code.LINE_UNBALANCED || issue.code() == Code.CLAIM_UNBALANCED);
  }

  static boolean omitsThePatientPart(RemitClaim reversal, Original original) {
    if (reversal.lines().size() != original.lines().size()) {
      return false;
    }
    long open = gap(reversal.chargeCents(), reversal.paidCents(), reversal.adjustments());
    for (int at = 0; at < reversal.lines().size(); at++) {
      RemitLine line = reversal.lines().get(at);
      if (gap(line.chargeCents(), line.paidCents(), line.adjustments())
          != original.patientPart(at + 1, line.lineId())) {
        return false;
      }
      open += cents(line.adjustments());
    }
    return open == original.patientCents();
  }

  private static long gap(long charge, long paid, List<Adjustment> adjustments) {
    return paid - (charge - cents(adjustments));
  }

  private static long cents(List<Adjustment> adjustments) {
    return adjustments.stream().mapToLong(Adjustment::cents).sum();
  }

  static List<RemitIssue> total(long paid, long claims, long providerCents, long providerEntries) {
    List<RemitIssue> issues = new ArrayList<>();
    if (claims - providerCents != paid) {
      issues.add(
          new RemitIssue(
              Level.REMITTANCE, null, Code.TOTAL_UNBALANCED, claims - providerCents, paid));
    }
    if (paid < 0) {
      issues.add(new RemitIssue(Level.REMITTANCE, null, Code.NEGATIVE_PAYMENT, null, paid));
    }
    if (providerEntries > MOST_PROVIDER_ENTRIES) {
      issues.add(
          tooMany(
              Level.REMITTANCE,
              Code.TOO_MANY_PROVIDER_ENTRIES,
              MOST_PROVIDER_ENTRIES,
              providerEntries));
    }
    return issues;
  }

  private static RemitIssue tooMany(Level level, Code code, long most, long found) {
    return new RemitIssue(level, null, code, most, found);
  }

  private static RemitIssue issue(BalanceIssue issue) {
    return switch (issue.level()) {
      case LINE ->
          new RemitIssue(
              Level.LINE,
              Integer.valueOf(issue.reference()),
              Code.LINE_UNBALANCED,
              issue.expected(),
              issue.found());
      case CHARGE ->
          new RemitIssue(Level.CLAIM, null, Code.CHARGE_DIFFERS, issue.expected(), issue.found());
      case CLAIM, TRANSACTION ->
          new RemitIssue(Level.CLAIM, null, Code.CLAIM_UNBALANCED, issue.expected(), issue.found());
    };
  }
}
