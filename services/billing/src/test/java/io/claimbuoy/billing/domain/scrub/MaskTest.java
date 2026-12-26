package io.claimbuoy.billing.domain.scrub;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MaskTest {

  @ParameterizedTest
  @CsvSource({
    "ZZ3*, ZZ301, true",
    "ZZ3*, ZZ3, true",
    "ZZ3*, ZZ201, false",
    "Z?1*, ZZ101, true",
    "Z?1*, ZZ201, false",
    "Z?1, ZZ1, true",
    "Z?1, Z1, false",
    "Z?1, ZZ12, false",
    "*, ZZ101, true",
    "*, '', true",
    "*01, ZZ101, true",
    "*01, ZZ1012, false",
    "Z*1*2, ZA1B1C2, true",
    "Z*1*2, ZA1B1C3, false",
    "Z.1, ZZ1, false",
    "'', '', true",
    "'', Z, false"
  })
  void covers(String mask, String text, boolean wanted) {
    assertThat(Mask.covers(mask, text)).isEqualTo(wanted);
  }

  @Test
  @Timeout(5)
  void aMaskCannotHang() {
    assertThat(Mask.covers("*A".repeat(30) + "*B", "A".repeat(100_000))).isFalse();
  }
}
