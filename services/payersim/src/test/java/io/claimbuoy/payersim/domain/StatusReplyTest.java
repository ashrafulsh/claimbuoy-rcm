package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.payersim.domain.Answers.Checked;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;

public class StatusReplyTest {

  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 10, 16);

  public static String question(int number, String member) {
    return """
        ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *261225*1015*^*00501*%09d*0*T*:~
        GS*HR*CLAIMBUOY*PAYERSIM*20261225*1015*%d*X*005010X212~
        ST*276*0001*005010X212~
        BHT*0010*13*ZZT1*20261225*1015~
        HL*1**20*1~
        NM1*PR*2*ZORBLATT*****PI*ZZPAY01~
        HL*2*1*21*1~
        NM1*41*2*QUILLFEATHER*****46*CLAIMBUOY~
        HL*3*2*19*1~
        NM1*1P*2*QUILLFEATHER*****XX*9000000015~
        HL*4*3*22*0~
        DMG*D8*19800229*U~
        NM1*IL*1*TESTERSON*WOBBLE****MI*%s~
        TRN*1*ZZT1~
        REF*EJ*0123456789ABCDEFG~
        AMT*T3*150~
        DTP*472*D8*20261224~
        SE*16*0001~
        GE*1*%d~
        IEA*1*%09d~
        """
        .formatted(number, number, member, number, number);
  }

  @Test
  void aKnownClaimIsAtWork() {
    assertThat(
            reply(
                Optional.of(
                    new Checked("0123456789ABCDEFG", "ZZM0000001", 15000, "ZZC0000000001", false))))
        .contains(
            "GS*HN*PAYERSIM*CLAIMBUOY*20261225*1016*1*X*005010X212~",
            "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~\nTRN*2*ZZT1~\n",
            "STC*ZZP1:ZZS02*20261225**150.00~",
            "REF*1K*ZZC0000000001~",
            "REF*EJ*0123456789ABCDEFG~",
            "DTP*472*D8*20261224~",
            "SE*16*0001~")
        .doesNotContain("DMG", "AMT", "ZZA3");
  }

  @Test
  void anUnknownAndARefusedClaimAreNotFound() {
    Checked refused = new Checked("0123456789ABCDEFG", "ZZM0000004", 15000, "ZZC1", true);

    assertThat(reply(Optional.empty()))
        .isEqualTo(reply(Optional.of(refused)))
        .contains("STC*ZZA3:ZZS01:IL*20261225~", "SE*15*0001~")
        .doesNotContain("REF*1K");
  }

  @Test
  void whatIsNoQuestionHasNoReply() {
    assertThat(StatusQuestion.read(EligibilityReplyTest.question(7, "ZZM1").getBytes(US_ASCII)))
        .isEmpty();
    assertThat(StatusQuestion.read("ISA".getBytes(US_ASCII))).isEmpty();
    assertThat(
            StatusQuestion.read(
                question(7, "ZZM1").replace("REF*EJ*0123456789ABCDEFG~", "").getBytes(US_ASCII)))
        .isEmpty();
  }

  private static String reply(Optional<Checked> claim) {
    StatusQuestion question =
        StatusQuestion.read(question(7, "ZZM0000001").getBytes(US_ASCII)).orElseThrow();
    return StatusReply.to(question, claim, 8, NOW);
  }
}
