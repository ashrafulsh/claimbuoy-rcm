package io.claimbuoy.edi.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitFile;
import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.edi.domain.RemitIssue.Level;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class RemitPropertyTest {

  private static final int FILES = 1_000;

  private enum Change {
    LINE(Set.of(Level.LINE)),
    CLAIM(Set.of(Level.CLAIM, Level.REMITTANCE)),
    PROVIDER(Set.of(Level.REMITTANCE)),
    PAYMENT(Set.of(Level.REMITTANCE));

    private final Set<Level> levels;

    Change(Set<Level> levels) {
      this.levels = levels;
    }
  }

  @Test
  void aBalancedFilePassesAndOneCentIsFoundWhereItIs() {
    for (int seed = 0; seed < FILES; seed++) {
      assertThat(RemitCheckTest.issues(file(seed, null))).as("file %d", seed).isEmpty();
      Change change = Change.values()[seed % Change.values().length];
      Set<Level> levels =
          RemitCheckTest.issues(file(seed, change)).stream()
              .map(RemitIssue::level)
              .collect(Collectors.toSet());
      assertThat(levels).as("file %d with a wrong %s", seed, change).isEqualTo(change.levels);
    }
  }

  private static byte[] file(int seed, Change change) {
    Random chance = new Random(seed);
    int claims = 1 + chance.nextInt(4);
    long total = 0;
    List<String[]> parts = new ArrayList<>();
    for (int claim = 1; claim <= claims; claim++) {
      boolean isWrong = claim == claims;
      long charge = 0;
      long open = 0;
      long patient = 0;
      List<String> lines = new ArrayList<>();
      for (int line = 1 + chance.nextInt(4); line > 0; line--) {
        long lineCharge = 1 + chance.nextInt(500_000);
        long contract = chance.nextLong(lineCharge + 1);
        long share = chance.nextLong(lineCharge - contract + 1);
        long paid = lineCharge - contract - share;
        long told = paid + (isWrong && line == 1 && change == Change.LINE ? 1 : 0);
        lines.add("SVC*HC:ZZ101*" + money(lineCharge) + "*" + money(told) + "**1");
        if (contract > 0) {
          lines.add("CAS*CO*ZZ001*" + money(contract));
        }
        if (share > 0) {
          lines.add("CAS*PR*ZZ003*" + money(share));
        }
        charge += lineCharge;
        patient += share;
        open += paid;
      }
      long whole = chance.nextLong(open + 1);
      long paid = open - whole;
      long told = paid + (isWrong && change == Change.CLAIM ? 1 : 0);
      List<String> segments = new ArrayList<>();
      segments.add(
          "CLP*PCN%d*1*%s*%s*%s*12*ZZICN%d"
              .formatted(claim, money(charge), money(told), money(patient), claim));
      if (whole > 0) {
        segments.add("CAS*CO*ZZ001*" + money(whole));
      }
      segments.addAll(lines);
      parts.add(segments.toArray(String[]::new));
      total += paid;
    }
    long taken = 1 + chance.nextLong(total + 1);
    parts.add(
        RemitFile.entries(
            "WO:ZZ1*" + money(taken + (change == Change.PROVIDER ? 1 : 0)),
            "L6:ZZ2*" + money(-taken)));
    return RemitFile.of(
        1 + seed,
        money(total + (change == Change.PAYMENT ? 1 : 0)),
        parts.toArray(String[][]::new));
  }

  private static String money(long cents) {
    return BigDecimal.valueOf(cents, 2).stripTrailingZeros().toPlainString();
  }
}
