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
