package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class InspectTest {
  @Test
  void showsTheTreeOfTwoClaims() throws IOException {
    String shown = inspect(Samples.resource("/claims/two-claims.txt"));

    assertThat(shown)
        .contains("claim PCN1 charge 150", "claim PCN2 charge 80", "interchange 41 complete")
        .endsWith("2 claims, charged 230, paid 0, 0 issues\n")
        .doesNotContain("ZZDEMO");
  }

  @Test
  void aChangedDigitNamesTheLevel() throws IOException {
    String claims =
        Samples.resource("/claims/two-claims.txt").replace("CLM*PCN2*80*", "CLM*PCN2*81*");

    assertThat(inspect(claims))
        .contains("does not balance: CHARGE PCN2, expected 80, found 81")
        .endsWith("1 issues\n");
    assertThat(inspect(Remits.file("81", Remits.SIMPLE)))
        .contains("does not balance: TRANSACTION ZZEFT1, expected 80, found 81");
  }

  @Test
  void showsAnswers() throws IOException {
    assertThat(inspect(AnswersTest.claimAnswer("HL*4*3*PT")))
        .contains("answer on level PT for PCN2: 3 states");
  }

  private static String inspect(String text) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new Inspect(new PrintStream(out, true, StandardCharsets.UTF_8))
        .read(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
    return out.toString(StandardCharsets.UTF_8);
  }
}
