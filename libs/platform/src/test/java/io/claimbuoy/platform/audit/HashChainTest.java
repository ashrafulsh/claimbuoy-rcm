package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HashChainTest {

  @Test
  void twoEntriesGiveTheHashesOfTheGoldenVector() {
    byte[] first = HashChain.next(HashChain.start(), Map.of("action", "CLAIM_VIEW", "seq", 1));
    byte[] second = HashChain.next(first, Map.of("action", "CLAIM_EDIT", "seq", 2));

    assertThat(HexFormat.of().formatHex(first))
        .isEqualTo("26c3b55deda2f4298cb9b116cbce871aa62571aafc05a1221631526f84908437");
    assertThat(HexFormat.of().formatHex(second))
        .isEqualTo("94f1c7c1c69043fa851dfc7c8744dd4807efc5ae38a834ad61036a1ef46e9206");
  }

  @Test
  void eachChainStartsAfterThirtyTwoZeroBytesOfItsOwn() {
    HashChain.start()[0] = 1;

    assertThat(HashChain.start()).isEqualTo(new byte[32]);
  }
}
