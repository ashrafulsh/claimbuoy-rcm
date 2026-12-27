package io.claimbuoy.x12;

import static io.claimbuoy.x12.BalanceIssue.Level.CLAIM;
import static io.claimbuoy.x12.BalanceIssue.Level.LINE;
import static io.claimbuoy.x12.BalanceIssue.Level.TRANSACTION;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RemitBalancerTest {
  private static final String[] TWO_LINES = {
    "CLP*PCN2*1*240*140*20*12*ZZICN2",
    "SVC*HC:ZZ101*150*80**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ002*20",
    "SVC*HC:ZZ102*90*60**1",
    "CAS*CO*ZZ001*30"
  };
  private static final String[] CLAIM_LEVEL = {
    "CLP*PCN3*1*240*130*20*12*ZZICN3",
    "CAS*CO*ZZ001*10",
    "SVC*HC:ZZ101*150*80**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ002*20",
    "SVC*HC:ZZ102*90*60**1",
    "CAS*CO*ZZ001*30"
  };
  private static final String[] REVERSAL = {
    "CLP*PCN1*22*-150*-80*-20*12*ZZICN1",
    "SVC*HC:ZZ101*-150*-80**-1",
    "CAS*CO*ZZ001*-50",
    "CAS*PR*ZZ003*-20"
  };
  private static final String[] CORRECTION = {
    "CLP*PCN1*1*150*60*40*12*ZZICN1B",
    "SVC*HC:ZZ101*150*60**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*40"
  };
  private static final String[] CORRECTED_TO_ZERO = {
    "CLP*PCN1*1*150*0*100*12*ZZICN1B",
    "SVC*HC:ZZ101*150*0**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*100"
  };
  private static final String[] REVERSAL_WITHOUT_PATIENT = {
    "CLP*PCN1*22*-150*-80**12*ZZICN1", "SVC*HC:ZZ101*-150*-80**-1", "CAS*CO*ZZ001*-50"
  };
  private static final String[] SECONDARY = {
    "CLP*PCN9*2*150*10**12*ZZICN9", "SVC*HC:ZZ101*150*10**1", "CAS*OA*ZZ020*130", "CAS*CO*ZZ001*10"
  };
  private static final String[] DENIAL = {
    "CLP*PCN1*4*150*0**12*ZZICN1", "SVC*HC:ZZ101*150*0**0", "CAS*CO*ZZ010*150"
  };
  private static final String[] DENIAL_REVERSED = {
    "CLP*PCN1*22*-150*0**12*ZZICN1", "SVC*HC:ZZ101*-150*0**0", "CAS*CO*ZZ010*-150"
  };

  static Stream<Arguments> balanced() {
    return Stream.of(
        Arguments.of("GV-01", "80", new String[][] {Remits.SIMPLE}),
        Arguments.of("GV-02", "140", new String[][] {TWO_LINES}),
        Arguments.of("GV-03", "130", new String[][] {CLAIM_LEVEL}),
        Arguments.of(
            "GV-04",
            "231.25",
            new String[][] {
              TWO_LINES, CLAIM_LEVEL, {"PLB*9000000015*20261231*L6:ZZ1*-1.25*WO:ZZ2*40"}
            }),
        Arguments.of("GV-05", "120", new String[][] {REVERSAL, CORRECTION, TWO_LINES}),
        Arguments.of(
            "GV-06 first",
            "0",
            new String[][] {REVERSAL, CORRECTION, {"PLB*9000000015*20261231*FB:ZZ1*-20"}}),
        Arguments.of(
            "GV-06 next", "120", new String[][] {TWO_LINES, {"PLB*9000000015*20261231*FB:ZZ1*20"}}),
        Arguments.of(
            "GV-07 first",
            "0",
            new String[][] {REVERSAL, CORRECTED_TO_ZERO, {"PLB*9000000015*20261231*WO:ZZ1*-80"}}),
        Arguments.of(
            "GV-07 later", "60", new String[][] {TWO_LINES, {"PLB*9000000015*20261231*WO:ZZ1*80"}}),
        Arguments.of("GV-09", "10", new String[][] {SECONDARY}),
        Arguments.of("GV-17 first", "0", new String[][] {DENIAL}),
        Arguments.of("GV-17 second", "80", new String[][] {DENIAL_REVERSED, Remits.SIMPLE}));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource
  void balanced(String name, String paid, String[][] parts) {
    String text = Remits.file(paid, parts);

    assertThat(Samples.issueTypes(Samples.read(text))).isEmpty();
    assertThat(Remits.balance(text)).isEmpty();
  }

  @Test
  void reversalWithoutPatientPartGivesOneLineAndOneClaimIssue() {
    assertThat(Remits.balance(Remits.file("-80", REVERSAL_WITHOUT_PATIENT)))
        .containsExactly(
            new BalanceIssue(LINE, "1", -10000, -8000),
            new BalanceIssue(CLAIM, "PCN1", -10000, -8000));
  }

  @Test
  void oneCentTooMuchOnTheLine() {
    String text =
        Remits.file("80", Remits.SIMPLE)
            .replace("SVC*HC:ZZ101:Z1*150*80*", "SVC*HC:ZZ101:Z1*150*80.01*");

    assertThat(Remits.balance(text)).containsExactly(new BalanceIssue(LINE, "1", 8000, 8001));
  }

  @Test
  void aWrongTotalNamesTheTrace() {
    assertThat(Remits.balance(Remits.file("80.01", Remits.SIMPLE)))
        .containsExactly(new BalanceIssue(TRANSACTION, "ZZEFT1", 8000, 8001));
  }

  @Test
  void readsSixAdjustmentsOfOneSegment() {
    String text =
        Remits.file(
            "0",
            new String[] {
              "CLP*PCN1*1*21*0**12*ZZICN1",
              "CAS*CO*ZZ001*1*1*ZZ002*2**ZZ003*3**ZZ004*4**ZZ005*5**ZZ006*6"
            });

    RemitClaim claim = Samples.only(Samples.read(text), RemitClaim.class).getFirst();

    assertThat(claim.adjustments())
        .extracting(X12Event.Adjustment::cents)
        .containsExactly(100L, 200L, 300L, 400L, 500L, 600L);
    assertThat(Remits.balance(text)).isEmpty();
  }

  @Test
  void theHeaderHasThePayersOwnCodeOnlyWhenItIsGiven() {
    String text = Remits.file("80", Remits.SIMPLE);
    String named = text.replace("PER*BL*ZZ DESK*TE*5550100~", "REF*2U*ZZPAY01~");

    assertThat(named).isNotEqualTo(text);
    assertThat(Samples.only(Samples.read(text), RemitHeader.class).getFirst().payerCode())
        .isEmpty();
    assertThat(Samples.only(Samples.read(named), RemitHeader.class).getFirst().payerCode())
        .isEqualTo("ZZPAY01");
  }

  @ParameterizedTest
  @ValueSource(strings = {"1E99999999", "1E5", "1-", "."})
  void aCountThatIsNoPlainNumberRefusesTheSet(String count) {
    String text = Remits.file("80", Remits.SIMPLE);

    for (String wrong :
        List.of(
            text.replace("*150*80**1~", "*150*80**" + count + "~"),
            text.replace("CAS*CO*ZZ001*50~", "CAS*CO*ZZ001*50*" + count + "~"))) {
      assertThat(wrong).isNotEqualTo(text);
      assertThat(Samples.only(Samples.read(wrong), TransactionEnd.class).getFirst().accepted())
          .isFalse();
    }
  }
}
