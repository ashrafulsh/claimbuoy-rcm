package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.AckClaim;
import io.claimbuoy.x12.X12Event.AckTransaction;
import io.claimbuoy.x12.X12Event.GroupEnd;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitProviderAdjustments;
import io.claimbuoy.x12.X12Event.SubmittedClaim;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class Inspect {
  private final PrintStream out;
  private final List<X12Event.ProviderAdjustment> adjustments = new ArrayList<>();
  private RemitHeader remittance;
  private long claims;
  private long charged;
  private long paid;
  private long paidBefore;
  private int issues;

  Inspect(PrintStream out) {
    this.out = out;
  }

  public static void main(String[] files) throws IOException {
    try (InputStream in = Files.newInputStream(Path.of(files[0]))) {
      if (new Inspect(System.out).read(in) > 0) {
        System.exit(1);
      }
    }
  }

  int read(InputStream in) throws IOException {
    new X12Reader().read(in, this::on);
    out.printf(
        "%d claims, charged %s, paid %s, %d issues%n",
        claims, Cents.format(charged), Cents.format(paid), issues);
    return issues;
  }

  private void on(X12Event event) {
    switch (event) {
      case InterchangeStart start ->
          out.printf(
              "interchange %d from %s to %s%n",
              start.envelope().controlNumber(),
              start.envelope().senderId(),
              start.envelope().receiverId());
      case InterchangeEnd end -> state("interchange", end.controlNumber(), end.accepted());
      case GroupEnd end -> state("  group", end.groupControl(), end.accepted());
      case TransactionStart start ->
          out.printf("    transaction %s %s%n", start.type(), start.setControl());
      case TransactionEnd end -> {
        total();
        state("    transaction", end.setControl(), end.accepted());
      }
      case SubmittedClaim submitted -> {
        Claim claim = submitted.claim();
        claim(claim.patientControlNumber(), claim.totalCents(), 0, claim.lines().size());
        RemitBalancer.checkCharges(claim).forEach(this::unbalanced);
      }
      case RemitHeader header -> {
        remittance = header;
        paidBefore = paid;
        adjustments.clear();
      }
      case RemitClaim claim -> {
        claim(
            claim.patientControlNumber(),
            claim.chargeCents(),
            claim.paidCents(),
            claim.lines().size());
        RemitBalancer.check(claim).forEach(this::unbalanced);
      }
      case RemitProviderAdjustments provider -> adjustments.addAll(provider.entries());
      case AckTransaction answer ->
          out.printf(
              "      answer to %s %s: %s, %d errors%n",
              answer.type(), answer.setControl(), answer.code(), answer.issues().size());
      case AckClaim answer ->
          out.printf(
              "      answer on level %s for %s: %d states%n",
              answer.level(), answer.reference(), answer.statuses().size());
      case Issue issue -> {
        issues++;
        out.println("      " + issue);
      }
      default -> {}
    }
  }

  private void state(String what, Object number, boolean accepted) {
    out.printf("%s %s %s%n", what, number, accepted ? "complete" : "refused");
  }

  private void claim(String number, long charge, long payment, int lines) {
    claims++;
    charged += charge;
    paid += payment;
    out.printf(
        "      claim %s charge %s paid %s, %d lines%n",
        number, Cents.format(charge), Cents.format(payment), lines);
  }

  private void total() {
    if (remittance != null) {
      RemitBalancer.checkTotals(
              remittance.trace(), remittance.paidCents(), paid - paidBefore, adjustments)
          .forEach(this::unbalanced);
      remittance = null;
    }
  }

  private void unbalanced(BalanceIssue issue) {
    issues++;
    out.printf(
        "      does not balance: %s %s, expected %s, found %s%n",
        issue.level(),
        issue.reference(),
        Cents.format(issue.expected()),
        Cents.format(issue.found()));
  }
}
