package io.claimbuoy.edi.application;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.edi.domain.Findings.State;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EligibilityReadingTest {

  private static final String TRACE = "CB000000000000000001";
  private static final LocalDate DAY = LocalDate.of(2026, 12, 26);
  private static final Partner.Details PARTNER =
      new Partner.Details(
          "Demo", List.of(), "CLAIMBUOY", "PAYERSIM", "http://x", 60, Partner.Status.ACTIVE);

  @Test
  void anActiveCoverageWithItsAmounts() {
    Findings found =
        found(
            "EB*1**ZA",
            "EB*B*IND*ZA****20",
            "EB*A*IND*ZA*****.2",
            "EB*C*IND*ZA***23*500",
            "EB*C*IND*ZA***29*100");

    assertThat(found.state()).isEqualTo(State.ACTIVE);
    assertThat(found.copayCents()).isEqualTo(2000);
    assertThat(found.coinsurance()).isEqualByComparingTo(new BigDecimal("0.2"));
    assertThat(found.deductibleTotalCents()).isEqualTo(50000);
    assertThat(found.deductibleLeftCents()).isEqualTo(10000);
    assertThat(found.benefits()).hasSize(5);
  }

  @ParameterizedTest
  @CsvSource({
    "EB*1**ZA, ACTIVE",
    "EB*1, ACTIVE",
    "EB*6**ZA, INACTIVE",
    "EB*1**ZA~EB*6**ZA, UNCLEAR",
    "EB*1**ZB, UNCLEAR",
    "EB*1**ZA**********HC:ZZ101, UNCLEAR",
    "EB*C*IND*ZA***23*500, UNCLEAR",
    "EB*QQ**ZA, UNCLEAR",
    "EB*6**ZB~EB*1**ZA, ACTIVE",
    "DTP*307*RD8*20260101-20261130~EB*1**ZA, UNCLEAR",
    "DTP*307*RD8*20260101-20261231~EB*1**ZA, ACTIVE",
    "EB*1**ZA~DTP*307*RD8*20270101-20271231, UNCLEAR",
    "DTP*307*D8*20260101~EB*1**ZA, ACTIVE",
    "DTP*307*D8*20270101~EB*1**ZA, UNCLEAR",
    "EB*1**ZA~DTP*356*D8*20260101, ACTIVE",
    "EB*1**ZA~DTP*356*D8*20270101, UNCLEAR",
    "EB*1**ZA~DTP*357*D8*20261231, ACTIVE",
    "EB*1**ZA~DTP*357*D8*20261130, UNCLEAR",
    "EB*1**ZA~EB*C*IND*ZA***23*500~DTP*357*D8*20261130, ACTIVE",
    "AAA*N**75*C, NOT_FOUND",
    "AAA*N**67*C, NOT_FOUND",
    "AAA*N**42*R, REJECTED",
    "AAA*N**75*C~AAA*N**42*R, REJECTED",
    "AAA*N**42*R~EB*1**ZA, REJECTED"
  })
  void neverActiveWithoutAClearWord(String segments, State state) {
    assertThat(found(segments.split("~")).state()).isEqualTo(state);
  }

  @Test
  void theLastDayOfAnEndedCoverageIsKept() {
    Findings found = found("DTP*307*RD8*20260101-20261130", "EB*6**ZA");

    assertThat(found.state()).isEqualTo(State.INACTIVE);
    assertThat(found.endedOn()).isEqualTo(LocalDate.of(2026, 11, 30));
  }

  @Test
  void amountsThatDifferOrAreNegativeAreNotGuessed() {
    Findings found =
        found(
            "EB*1**ZA",
            "EB*B*IND*ZA****20",
            "EB*B*IND*ZA****35",
            "EB*C*FAM*ZA***23*900",
            "EB*C*IND*ZA***23*500",
            "EB*C*IND*ZA***29*-5",
            "EB*A*IND*ZA*****.2****N");

    assertThat(found.copayCents()).isNull();
    assertThat(found.deductibleTotalCents()).isEqualTo(50000);
    assertThat(found.deductibleLeftCents()).isNull();
    assertThat(found.coinsurance()).isNull();
    assertThat(found.benefits()).hasSize(7);
  }

  @Test
  void anAmountOfAnotherPeriodIsNotTheWholeDeductible() {
    Findings found =
        found("EB*1**ZA", "EB*C*IND*ZA***24*400", "EB*C*IND*ZA***29*100", "EB*C*IND*ZA****500");

    assertThat(found.deductibleTotalCents()).isNull();
    assertThat(found.deductibleLeftCents()).isEqualTo(10000);
    assertThat(found.benefits()).hasSize(4);
  }

  @Test
  void anotherMemberIdAndTextsAreKeptApart() {
    Findings found =
        EligibilityReading.of(
                answer("PAYERSIM", TRACE, "ZZM0000009", "EB*1**ZA", "MSG*ZZ CALL WOBBLE"),
                PARTNER,
                TRACE,
                "ZZM0000001",
                "ZA",
                DAY)
            .findings();

    assertThat(found.otherMember()).isTrue();
    assertThat(found.words().memberId()).isEqualTo("ZZM0000009");
    assertThat(found.words().texts()).containsExactly("ZZ CALL WOBBLE");
    assertThat(found.toString()).doesNotContain("WOBBLE", "ZZM0000009");
  }

  @Test
  void anAnswerToAnotherQuestionSaysNothing() {
    assertThat(
            read(answer("PAYERSIM", "CB000000000000000002", "ZZM0000001", "EB*1**ZA"))
                .findings()
                .state())
        .isEqualTo(State.UNCLEAR);
  }

  @Test
  void aWrongParentOrPartnerOrNoFileAtAllIsUnclear() {
    var parent = read(answer("PAYERSIM", TRACE, "ZZM0000001", "EB*1**ZA", "HL*4*1*22*0"));
    var stranger = read(answer("SOMEBODY", TRACE, "ZZM0000001", "EB*1**ZA"));
    var nothing = read("<html>".getBytes(US_ASCII));

    assertThat(parent.findings().state()).isEqualTo(State.UNCLEAR);
    assertThat(stranger.findings().state()).isEqualTo(State.UNCLEAR);
    assertThat(stranger.trouble()).contains(RawFile.Reason.WRONG_PARTNER);
    assertThat(nothing.findings().state()).isEqualTo(State.UNCLEAR);
    assertThat(nothing.trouble()).contains(RawFile.Reason.UNREADABLE);
  }

  @Test
  void aRefusalOfTheWholeQuestionNeedsNoNumber() {
    String text = new String(answer("PAYERSIM", TRACE, "ZZM0000001"), US_ASCII);
    int start = text.indexOf("HL*1");
    int end = text.indexOf("SE*");
    byte[] refused =
        (text.substring(0, start)
                + "HL*1**20*0~\nAAA*Y**42*R~\nNM1*PR*2*ZORBLATT*****PI*ZZPAY01~\nSE*6*0001~\n"
                + text.substring(text.indexOf("~", end) + 2))
            .getBytes(US_ASCII);

    assertThat(read(refused).findings().state()).isEqualTo(State.REJECTED);
    assertThat(read(refused).findings().refusals()).containsExactly("42");
  }

  private static Findings found(String... segments) {
    return read(answer("PAYERSIM", TRACE, "ZZM0000001", segments)).findings();
  }

  private static EligibilityReading read(byte[] content) {
    return EligibilityReading.of(content, PARTNER, TRACE, "ZZM0000001", "ZA", DAY);
  }

  private static byte[] answer(String sender, String trace, String member, String... segments) {
    String lines = segments.length == 0 ? "" : String.join("~\n", segments) + "~\n";
    return """
        ISA*00*          *00*          *ZZ*%-15s*ZZ*CLAIMBUOY      *261225*1015*^*00501*000000007*0*T*:~
        GS*HB*PAYERSIM*CLAIMBUOY*20261225*1015*5*X*005010X279A1~
        ST*271*0001*005010X279A1~
        BHT*0022*11*%s*20261225*1015~
        HL*1**20*1~
        NM1*PR*2*ZORBLATT*****PI*ZZPAY01~
        HL*2*1*21*1~
        NM1*1P*2*QUILLFEATHER*****XX*9000000015~
        HL*3*2*22*0~
        TRN*2*%s*9000000015~
        NM1*IL*1*TESTERSON*WOBBLE****MI*%s~
        %sSE*%d*0001~
        GE*1*5~
        IEA*1*000000007~
        """
        .formatted(sender, trace, trace, member, lines, segments.length + 10)
        .getBytes(US_ASCII);
  }
}
