package io.claimbuoy.edi.application;

import static io.claimbuoy.edi.domain.RemitIssue.Code.CHARGE_DIFFERS;
import static io.claimbuoy.edi.domain.RemitIssue.Code.CLAIM_UNBALANCED;
import static io.claimbuoy.edi.domain.RemitIssue.Code.LINE_UNBALANCED;
import static io.claimbuoy.edi.domain.RemitIssue.Code.NEGATIVE_PAYMENT;
import static io.claimbuoy.edi.domain.RemitIssue.Code.TOO_MANY_ADJUSTMENTS;
import static io.claimbuoy.edi.domain.RemitIssue.Code.TOO_MANY_LINES;
import static io.claimbuoy.edi.domain.RemitIssue.Code.TOO_MANY_PROVIDER_ENTRIES;
import static io.claimbuoy.edi.domain.RemitIssue.Code.TOTAL_UNBALANCED;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.RemitFile;
import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.x12.Issue;
import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitProviderAdjustments;
import io.claimbuoy.x12.X12Reader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RemitCheckTest {

  static Stream<Arguments> golden() {
    return Stream.of(
        Arguments.of("GV-01", "80", new String[][] {RemitFile.SIMPLE}, 8000),
        Arguments.of("GV-02", "140", new String[][] {RemitFile.TWO_LINES}, 14000),
        Arguments.of("GV-03", "130", new String[][] {RemitFile.CLAIM_LEVEL}, 13000),
        Arguments.of(
            "GV-04",
            "231.25",
            new String[][] {
              RemitFile.TWO_LINES,
              RemitFile.CLAIM_LEVEL,
              RemitFile.entries("L6:ZZ1*-1.25*WO:ZZ2*40")
            },
            23125),
        Arguments.of(
            "GV-05",
            "120",
            new String[][] {RemitFile.REVERSAL, RemitFile.CORRECTION, RemitFile.TWO_LINES},
            12000),
        Arguments.of(
            "GV-06 first",
            "0",
            new String[][] {
              RemitFile.REVERSAL, RemitFile.CORRECTION, RemitFile.entries("FB:ZZ1*-20")
            },
            0),
        Arguments.of(
            "GV-06 next",
            "120",
            new String[][] {RemitFile.TWO_LINES, RemitFile.entries("FB:ZZ1*20")},
            12000),
        Arguments.of(
            "GV-07 first",
            "0",
            new String[][] {
              RemitFile.REVERSAL, RemitFile.CORRECTED_TO_ZERO, RemitFile.entries("WO:ZZ1*-80")
            },
            0),
        Arguments.of(
            "GV-07 later",
            "60",
            new String[][] {RemitFile.TWO_LINES, RemitFile.entries("WO:ZZ1*80")},
            6000),
        Arguments.of("GV-09", "10", new String[][] {RemitFile.SECONDARY}, 1000),
        Arguments.of("GV-17 first", "0", new String[][] {RemitFile.DENIAL}, 0),
        Arguments.of(
            "GV-17 second",
            "80",
            new String[][] {RemitFile.DENIAL_REVERSED, RemitFile.SIMPLE},
            8000));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("golden")
  void aGoldenFileHasNoIssue(String name, String paid, String[][] parts, long cents) {
    assertThat(issues(RemitFile.of(7, paid, parts))).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("golden")
  void aCentMoreInTheTotalIsATotalIssue(String name, String paid, String[][] parts, long cents) {
    String more = BigDecimal.valueOf(cents + 1, 2).toPlainString();

    assertThat(issues(RemitFile.of(7, more, parts)))
        .containsExactly(
            new RemitIssue(RemitIssue.Level.REMITTANCE, null, TOTAL_UNBALANCED, cents, cents + 1));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("golden")
  void aCentMoreInTheClaimIsAClaimIssueAndATotalIssue(
      String name, String paid, String[][] parts, long cents) {
    String[] head = parts[0][0].split("\\*", -1);
    long right = cents(head[4]);
    head[4] = BigDecimal.valueOf(right + 1, 2).toPlainString();
    parts[0] = parts[0].clone();
    parts[0][0] = String.join("*", head);

    assertThat(issues(RemitFile.of(7, paid, parts)))
        .containsExactly(
            new RemitIssue(RemitIssue.Level.CLAIM, null, CLAIM_UNBALANCED, right, right + 1),
            new RemitIssue(RemitIssue.Level.REMITTANCE, null, TOTAL_UNBALANCED, cents + 1, cents));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("golden")
  void aCentMoreInTheLastLineIsALineIssueOnly(
      String name, String paid, String[][] parts, long cents) {
    parts[0] = parts[0].clone();
    int line = 0;
    int at = 0;
    for (int one = 0; one < parts[0].length; one++) {
      if (parts[0][one].startsWith("SVC")) {
        line++;
        at = one;
      }
    }
    String[] service = parts[0][at].split("\\*", -1);
    long right = cents(service[3]);
    service[3] = BigDecimal.valueOf(right + 1, 2).toPlainString();
    parts[0][at] = String.join("*", service);

    assertThat(issues(RemitFile.of(7, paid, parts)))
        .containsExactly(
            new RemitIssue(RemitIssue.Level.LINE, line, LINE_UNBALANCED, right, right + 1));
  }

  @Test
  void aReversalWithoutThePatientPartHasTwoIssuesHere() {
    assertThat(issues(RemitFile.of(7, "-80", new String[][] {RemitFile.REVERSAL_WITHOUT_PATIENT})))
        .containsExactly(
            new RemitIssue(RemitIssue.Level.LINE, 1, LINE_UNBALANCED, -10000L, -8000L),
            new RemitIssue(RemitIssue.Level.CLAIM, null, CLAIM_UNBALANCED, -10000L, -8000L),
            new RemitIssue(RemitIssue.Level.REMITTANCE, null, NEGATIVE_PAYMENT, null, -8000L));
  }

  @Test
  void aChargeThatIsNotTheSumOfItsLinesIsOnlyAWarning() {
    String[] split = {
      "CLP*PCN1*1*200*130*20*12*ZZICN1",
      "SVC*HC:ZZ101*150*80**1",
      "CAS*CO*ZZ001*50",
      "CAS*PR*ZZ003*20"
    };

    List<RemitIssue> issues = issues(RemitFile.of(7, "130", new String[][] {split}));

    assertThat(issues)
        .containsExactly(
            new RemitIssue(RemitIssue.Level.CLAIM, null, CHARGE_DIFFERS, 15000L, 20000L));
    assertThat(issues.getFirst().holds()).isFalse();
  }

  @Test
  void aClaimWithoutLinesIsCheckedAsAWhole() {
    String[] whole = {"CLP*PCN1*1*150*80*20*12*ZZICN1", "CAS*CO*ZZ001*50", "CAS*PR*ZZ003*20"};

    assertThat(issues(RemitFile.of(7, "80", new String[][] {whole}))).isEmpty();
  }

  @Test
  void aClaimWithTooMuchDetailIsHeldForThatOnly() {
    assertThat(RemitCheck.claim(claim(200, 1))).isEmpty();
    assertThat(RemitCheck.claim(claim(201, 1)))
        .containsExactly(new RemitIssue(RemitIssue.Level.CLAIM, null, TOO_MANY_LINES, 200L, 201L));
    assertThat(RemitCheck.claim(claim(10, 100))).isEmpty();
    assertThat(RemitCheck.claim(claim(7, 143)))
        .containsExactly(
            new RemitIssue(RemitIssue.Level.CLAIM, null, TOO_MANY_ADJUSTMENTS, 1000L, 1001L));
  }

  @Test
  void aRemittanceTellsAtMostTwoThousandProviderEntries() {
    assertThat(RemitCheck.total(8000, 8000, 0, 2000)).isEmpty();
    assertThat(RemitCheck.total(8000, 8000, 0, 2001))
        .containsExactly(
            new RemitIssue(
                RemitIssue.Level.REMITTANCE, null, TOO_MANY_PROVIDER_ENTRIES, 2000L, 2001L));
  }

  private static RemitClaim claim(int lines, int adjustments) {
    X12Event.Adjustment one = new X12Event.Adjustment("CO", "ZZ001", 1, "");
    X12Event.RemitLine line =
        new X12Event.RemitLine(
            "",
            null,
            "ZZ101",
            List.of(),
            adjustments,
            0,
            "1",
            Collections.nCopies(adjustments, one),
            List.of());
    return new RemitClaim(
        1,
        "PCN1",
        "1",
        (long) lines * adjustments,
        0,
        0,
        "ZZICN1",
        "1",
        "",
        "",
        "",
        List.of(),
        Collections.nCopies(lines, line));
  }

  private static long cents(String amount) {
    return new BigDecimal(amount).movePointRight(2).longValueExact();
  }

  static List<RemitIssue> issues(byte[] file) {
    List<X12Event> events = new ArrayList<>();
    try {
      new X12Reader().read(new ByteArrayInputStream(file), events::add);
    } catch (IOException impossible) {
      throw new IllegalStateException(impossible);
    }
    assertThat(events).noneMatch(Issue.class::isInstance);
    List<RemitClaim> claims = only(events, RemitClaim.class);
    List<X12Event.ProviderAdjustment> entries =
        only(events, RemitProviderAdjustments.class).stream()
            .flatMap(one -> one.entries().stream())
            .toList();
    return Stream.concat(
            claims.stream().flatMap(claim -> RemitCheck.claim(claim).stream()),
            RemitCheck.total(
                only(events, RemitHeader.class).getFirst().paidCents(),
                claims.stream().mapToLong(RemitClaim::paidCents).sum(),
                entries.stream().mapToLong(X12Event.ProviderAdjustment::cents).sum(),
                entries.size())
                .stream())
        .toList();
  }

  private static <T> List<T> only(List<X12Event> events, Class<T> type) {
    return events.stream().filter(type::isInstance).map(type::cast).toList();
  }
}
