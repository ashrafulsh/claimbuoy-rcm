package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class AuthorizationReplyTest {

  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 10, 16);

  public static String question(int number, String trace, String member) {
    return """
        ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *261225*1015*^*00501*%09d*0*T*:~
        GS*HI*CLAIMBUOY*PAYERSIM*20261225*1015*%d*X*005010X217~
        ST*278*0001*005010X217~
        BHT*0007*13*%s*20261225*1015~
        HL*1**20*1~
        NM1*X3*2*QUIBBLE*****PI*ZZPAY03~
        HL*2*1*21*1~
        NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015~
        HL*3*2*22*1~
        NM1*IL*1*TESTERSON*WOBBLE****MI*%s~
        DMG*D8*19800229*U~
        HL*4*3*EV*1~
        TRN*1*%s*9000000015~
        UM*HS*I**11:B~
        DTP*AAH*RD8*20270104-20270331~
        NM1*SJ*1*ZZDOCTOR*DEMO****XX*9000000056~
        HL*5*4*SS*0~
        DTP*472*RD8*20270104-20270331~
        SV1*HC:ZZ301**UN*2~
        HL*6*4*SS*0~
        DTP*472*D8*20270104~
        SV1*HC:ZZ302**UN*1~
        SE*21*0001~
        GE*1*%d~
        IEA*1*%09d~
        """
        .formatted(number, number, trace, member, trace, number, number);
  }

  @Test
  void anApprovalSpeaksOfEachService() {
    assertThat(reply("ZZM0000001"))
        .contains(
            "GS*HI*PAYERSIM*CLAIMBUOY*20261225*1016*1*X*005010X217~",
            "BHT*0007*11*CB000000000000000007*20261225*1016*18~",
            "TRN*2*CB000000000000000007*9000000015~\nHCR*A1*ZZA7~\nHL*5*4*SS*0~\nHCR*A1*ZZA7~",
            "DTP*472*RD8*20270104-20270331~\nSV1*HC:ZZ301**UN*2~",
            "HL*6*4*SS*0~\nHCR*A1*ZZA7~\nDTP*472*D8*20270104~\nSV1*HC:ZZ302**UN*1~",
            "SE*20*0001~")
        .doesNotContain("DMG", "UM*", "NM1*SJ");
  }

  @Test
  void aRefusalHasNoNumber() {
    assertThat(reply("ZZM0000019")).contains("HCR*A3**0F~").doesNotContain("ZZA7", "SV1");
  }

  @Test
  void aPartGivesOneUnitLess() {
    assertThat(reply("ZZM0000008"))
        .contains("HCR*A2*ZZA7~\nHL*5*4*SS*0~\nHCR*A1*ZZA7~", "HL*6*4*SS*0~\nHCR*A3**0F~");
  }

  @Test
  void whatWaitsSaysOnlyThat() {
    AuthorizationQuestion question = read("ZZM0000013");

    assertThat(AuthorizationReply.to(question, Ruling.later(), 8, NOW))
        .contains("HCR*A4~\nSE*")
        .doesNotContain("SV1");
  }

  @ParameterizedTest
  @CsvSource({"SV1*HC:ZZ301,SV1*HC", "20270104-20270331,nothing", "UN*2,UN*x", "TRN*1*,TRN*1**"})
  void whatIsBrokenIsNoQuestion(String right, String wrong) {
    byte[] broken =
        question(7, "CB000000000000000007", "ZZM0000001").replace(right, wrong).getBytes(US_ASCII);

    assertThat(AuthorizationQuestion.read(broken)).isEmpty();
    assertThat(
            AuthorizationQuestion.read(
                EligibilityReplyTest.question(7, "ZZM0000001").getBytes(US_ASCII)))
        .isEmpty();
  }

  private static AuthorizationQuestion read(String member) {
    return AuthorizationQuestion.read(
            question(7, "CB000000000000000007", member).getBytes(US_ASCII))
        .orElseThrow();
  }

  private static String reply(String member) {
    AuthorizationQuestion question = read(member);
    return AuthorizationReply.to(question, Ruling.on(question.asked(), "ZZA7"), 8, NOW);
  }
}
