package io.claimbuoy.payersim.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SentClaimTest {

  private static final String HEAD =
      "ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       "
          + "*261225*1015*^*00501*000000007*0*T*:~\n";

  @Test
  void readsEveryClaimWithItsOwnMember() {
    String file =
        HEAD
            + """
            HL*2*1*22*0~
            NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
            CLM*PCN1*150***11:B:1*Y*A*Y*Y~
            NM1*IL*1*TESTERSON*OTHER****MI*ZZM0000099~
            CLM*PCN2*80.5***11:B:7*Y*A*Y*Y~
            HL*3*1*22*0~
            NM1*IL*1*TESTERSON*WIBBLE****MI*ZZM0000002~
            CLM*PCN3*0***11:B:8*Y*A*Y*Y~
            """;

    assertThat(SentClaim.read(file.getBytes(US_ASCII)))
        .containsExactly(
            new SentClaim("ZZM0000001", "PCN1", "1", 15000),
            new SentClaim("ZZM0000001", "PCN2", "7", 8050),
            new SentClaim("ZZM0000002", "PCN3", "8", 0));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "CLM*PCN1*150***11:B:1~",
        "NM1*IL*1*A*B****MI*M1~CLM*PCN1*1.505***11:B:1~",
        "NM1*IL*1*A*B****MI*M1~CLM*PCN1*-1***11:B:1~",
        "NM1*IL*1*A*B****MI*M1~CLM*PCN1*150***11~",
        "NM1*IL*1*A*B****MI*M1~CLM**150***11:B:1~",
        "NM1*IL*1*A*B****MI*M1~CLM*PCN1~",
        "NM1*IL*1*A*B****MI*M1~CLM*PCN1*150***11:B:X~"
      })
  void leavesOutWhatIsNoWholeClaim(String text) {
    assertThat(SentClaim.read((HEAD + text).getBytes(US_ASCII))).isEmpty();
  }
}
