package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

public class EligibilityReplyTest {

  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 10, 16);

  public static String question(int number, String member) {
    return """
        ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *261225*1015*^*00501*%09d*0*T*:~
        GS*HS*CLAIMBUOY*PAYERSIM*20261225*1015*%d*X*005010X279A1~
        ST*270*0001*005010X279A1~
        BHT*0022*13*CB0000000000000001*20261225*1015~
        HL*1**20*1~
        NM1*PR*2*ZORBLATT*****PI*ZZPAY01~
        HL*2*1*21*1~
        NM1*1P*2*QUILLFEATHER*****XX*9000000015~
        HL*3*2*22*0~
        TRN*1*CB0000000000000001*9000000015~
        NM1*IL*1*TESTERSON*WOBBLE****MI*%s~
        DMG*D8*19800229*U~
        DTP*291*D8*20261226~
        EQ*ZA~
        SE*13*0001~
        GE*1*%d~
        IEA*1*%09d~
        """
        .formatted(number, number, member, number, number);
  }

  @Test
  void anActiveCoverageHasItsAmounts() {
    assertThat(reply("ZZM0000001"))
        .contains(
            "GS*HB*PAYERSIM*CLAIMBUOY*20261225*1016*1*X*005010X279A1~",
            "BHT*0022*11*CB0000000000000001*20261225*1016~",
            "TRN*2*CB0000000000000001*9000000015~",
            "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~",
            "EB*1**ZA~",
            "EB*B*IND*ZA****20~",
            "EB*C*IND*ZA***23*500~",
            "EB*C*IND*ZA***29*100~",
            "SE*16*0001~")
        .doesNotContain("DMG", "EQ*");
  }

  @Test
  void theMemberWithNineteenAtTheEndIsNotCovered() {
    assertThat(reply("ZZM0000019"))
        .contains("DTP*307*RD8*20260101-20261130~", "EB*6**ZA~")
        .doesNotContain("EB*1", "EB*C");
  }

  @Test
  void whatIsNoQuestionHasNoReply() {
    assertThat(EligibilityQuestion.read(AnswersTest.CLAIMS.getBytes(US_ASCII))).isEmpty();
    assertThat(EligibilityQuestion.read("ISA".getBytes(US_ASCII))).isEmpty();
  }

  @Test
  void theScenarioIsTheEndOfTheMemberId() {
    assertThat(scenario("ZZM0000020")).isEqualTo(20);
    assertThat(scenario("ZZM-B")).isEqualTo(1);
    assertThat(scenario("ZZM0000099")).isEqualTo(1);
  }

  private static int scenario(String member) {
    return EligibilityQuestion.read(question(7, member).getBytes(US_ASCII))
        .orElseThrow()
        .scenario();
  }

  private static String reply(String member) {
    EligibilityQuestion question =
        EligibilityQuestion.read(question(7, member).getBytes(US_ASCII)).orElseThrow();
    return EligibilityReply.to(question, 8, NOW, LocalDate.of(2026, 12, 25));
  }
}
