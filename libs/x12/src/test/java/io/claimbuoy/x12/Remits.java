package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.ProviderAdjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitProviderAdjustments;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

final class Remits {
  static final String[] SIMPLE = {
    "CLP*PCN1*1*150*80*20*12*ZZICN1",
    "NM1*QC*1*ZZDEMO*CHILD****MI*ZZM1",
    "SVC*HC:ZZ101:Z1*150*80**1",
    "DTM*472*20261201",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*20",
    "REF*6R*L1"
  };

  private Remits() {}

  static String file(String paid, String[]... parts) {
    return Interchange.remittance().with(body(paid, parts)).text();
  }

  static String[] body(String paid, String[]... parts) {
    List<String> segments =
        new ArrayList<>(
            List.of(
                "BPR*I*"
                    + paid
                    + "*C*ACH*CCP*01*999999999*DA*123*1009999999**01*999999999*DA*1"
                    + "*20261222",
                "TRN*1*ZZEFT1*1009999999",
                "DTM*405*20261222",
                "N1*PR*ZZ PAYER ONE",
                "N3*1 ZZ STREET",
                "N4*DEMOVILLE*ZZ*00000",
                "PER*BL*ZZ DESK*TE*5550100",
                "N1*PE*ZZ DEMO GROUP*XX*9000000015",
                "LX*1"));
    Arrays.stream(parts).flatMap(Stream::of).forEach(segments::add);
    return segments.toArray(String[]::new);
  }

  static List<BalanceIssue> balance(String text) {
    List<X12Event> events = Samples.read(text);
    List<RemitClaim> claims = Samples.only(events, RemitClaim.class);
    RemitHeader header = Samples.only(events, RemitHeader.class).getFirst();
    List<ProviderAdjustment> entries =
        Samples.only(events, RemitProviderAdjustments.class).stream()
            .flatMap(adjustments -> adjustments.entries().stream())
            .toList();
    List<BalanceIssue> issues = new ArrayList<>();
    claims.forEach(claim -> issues.addAll(RemitBalancer.check(claim)));
    issues.addAll(
        RemitBalancer.checkTotals(
            header.trace(),
            header.paidCents(),
            claims.stream().mapToLong(RemitClaim::paidCents).sum(),
            entries));
    return issues;
  }
}
