package io.claimbuoy.billing.domain.claim;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class PcnTest {

  @Test
  void alphabetAndLength() {
    RandomGenerator random = new Random(7);
    Set<String> all = new HashSet<>();
    Set<Character> signs = new HashSet<>();
    for (int times = 0; times < 2_000; times++) {
      String pcn = Pcn.next(random);
      assertThat(pcn).matches("[0-9A-HJKMNP-TV-Z]{17}");
      all.add(pcn);
      pcn.chars().forEach(one -> signs.add((char) one));
    }
    assertThat(all).hasSize(2_000);
    assertThat(signs).hasSize(32);
  }

  @Test
  void everySignTakesFiveBitsOfItsOwn() {
    RandomGenerator counting =
        new RandomGenerator() {
          private int next;

          @Override
          public long nextLong() {
            throw new AssertionError("one sign is one small number");
          }

          @Override
          public int nextInt(int bound) {
            assertThat(bound).isEqualTo(32);
            return next++;
          }
        };
    assertThat(Pcn.next(counting)).isEqualTo("0123456789ABCDEFG");
    assertThat(Pcn.next(new Fixed(31))).isEqualTo("Z".repeat(17));
  }

  private record Fixed(int value) implements RandomGenerator {

    @Override
    public long nextLong() {
      return value;
    }

    @Override
    public int nextInt(int bound) {
      return value;
    }
  }
}
