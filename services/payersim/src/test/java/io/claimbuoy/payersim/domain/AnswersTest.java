package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AnswersTest {

  static final String CLAIMS =
      """
      ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *261225*1015*^*00501*000000007*1*T*:~
      GS*HC*CLAIMBUOY*PAYERSIM*20261225*1015*3*X*005010X222A1~
      ST*837*0001*005010X222A1~
      SE*2*0001~
      ST*837*0002*005010X222A1~
      SE*2*0002~
      GE*2*3~
      IEA*1*000000007~
      """;
  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 10, 16);

  @Test
  void readsWhatAnAnswerNeeds() {
    assertThat(SentEnvelope.read(CLAIMS.getBytes(US_ASCII)))
        .contains(
            new SentEnvelope(
                "CLAIMBUOY",
                "PAYERSIM",
                "261225",
                "1015",
                7,
                true,
                List.of(
                    new SentEnvelope.Group(
                        "HC",
                        3,
                        List.of(
                            new SentEnvelope.Set("837", "0001"),
                            new SentEnvelope.Set("837", "0002"))))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "ISA", "PK\u0003\u0004", "ISA*00*short~"})
  void whatIsNoEnvelopeIsNotRead(String text) {
    assertThat(SentEnvelope.read(text.getBytes(US_ASCII))).isEmpty();
    assertThat(SentEnvelope.read((text + " ".repeat(200)).getBytes(US_ASCII))).isEmpty();
  }

  @Test
  void aFileThatEndsInTheMiddleIsStillAnEnvelope() {
    byte[] half = CLAIMS.substring(0, CLAIMS.indexOf("SE*2*0002")).getBytes(US_ASCII);

    assertThat(SentEnvelope.read(half).orElseThrow().groups()).isEmpty();
  }

  @Test
  void acceptsEachSetOfAGroup() {
    String answer =
        Answers.accepted(SentEnvelope.read(CLAIMS.getBytes(US_ASCII)).orElseThrow(), 12, NOW);

    assertThat(answer)
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *261225*1016*^*00501*000000012*0*T*:~
            GS*FA*PAYERSIM*CLAIMBUOY*20261225*1016*1*X*005010X231A1~
            ST*999*0001*005010X231A1~
            AK1*HC*3*005010X222A1~
            AK2*837*0001*005010X222A1~
            IK5*A~
            AK2*837*0002*005010X222A1~
            IK5*A~
            AK9*A*2*2*2~
            SE*8*0001~
            GE*1*1~
            IEA*1*000000012~
            """);
  }

  @Test
  void theFrontDoorNamesEachClaim() {
    String answer =
        Answers.frontDoor(
            SentEnvelope.read(CLAIMS.getBytes(US_ASCII)).orElseThrow(),
            List.of(
                new Answers.Checked("PCN1", "ZZM01", 15000, "ZZC0000000001", false),
                new Answers.Checked("PCN2", "ZZM04", 9950, "ZZC0000000002", true)),
            14,
            NOW);

    assertThat(answer)
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *261225*1016*^*00501*000000014*0*T*:~
            GS*HN*PAYERSIM*CLAIMBUOY*20261225*1016*1*X*005010X214~
            ST*277*0001*005010X214~
            BHT*0085*08*000000014*20261225*1016*TH~
            HL*1**20*1~
            NM1*PR*2*DEMO PAYER*****PI*PAYERSIM~
            TRN*1*000000014~
            HL*2*1*21*1~
            NM1*41*2*CLAIMBUOY*****46*CLAIMBUOY~
            TRN*2*000000007~
            STC*ZZA1:ZZS02*20261225*WQ*249.50~
            HL*3*2*19*1~
            NM1*85*2*DEMO PRACTICE*****XX*9999999999~
            HL*4*3*PT~
            NM1*QC*1*DEMO PATIENT*****MI*ZZM01~
            TRN*2*PCN1~
            STC*ZZA2:ZZS02*20261225*WQ*150.00~
            REF*1K*ZZC0000000001~
            HL*5*3*PT~
            NM1*QC*1*DEMO PATIENT*****MI*ZZM04~
            TRN*2*PCN2~
            STC*ZZA3:ZZS01:IL*20261225*U*99.50~
            SE*21*0001~
            GE*1*1~
            IEA*1*000000014~
            """);
  }

  @Test
  void refusesAnEnvelopeWithItsNumber() {
    String answer =
        Answers.envelopeRefused(
            SentEnvelope.read(CLAIMS.getBytes(US_ASCII)).orElseThrow(), 13, NOW);

    assertThat(answer)
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *261225*1016*^*00501*000000013*0*T*:~
            TA1*000000007*261225*1015*R*006~
            IEA*0*000000013~
            """);
  }
}
