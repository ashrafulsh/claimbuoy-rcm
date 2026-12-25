package io.claimbuoy.platform.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BlindIndexTest {

  private final BlindIndex index = new BlindIndex(() -> FieldCipherTest.key(1));
  private final BlindIndex ofAnotherTenant = new BlindIndex(() -> FieldCipherTest.key(2));

  @ParameterizedTest
  @ValueSource(strings = {"Smith", "SMITH ", "smith", "\tＳｍｉｔｈ\u00a0"})
  void oneNameHasOneValue(String written) {
    assertThat(index.of("name", written)).hasSize(32).isEqualTo(index.of("name", "Smith"));
  }

  @Test
  void spacesInsideAreOneSpaceAndAccentsHaveOneForm() {
    assertThat(index.of("name", "van  der\u2003Zoe\u0308"))
        .isEqualTo(index.of("name", "VAN DER ZOË"));
    assertThat(index.of("name", "Zoe")).isNotEqualTo(index.of("name", "Zoë"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"O\u2019Sample", "O\u2018Sample", "O\u02BCSample", "O`Sample", "o'sample"})
  void everyApostropheIsOne(String written) {
    assertThat(index.of("name", written)).isEqualTo(index.of("name", "O'Sample"));
  }

  @Test
  void anotherTenantHasAnotherValue() {
    assertThat(ofAnotherTenant.of("name", "Smith")).isNotEqualTo(index.of("name", "Smith"));
  }

  @Test
  void whatIsIndexedAndWhereOneValueEndsBelongToTheValue() {
    assertThat(index.of("member", "A1")).isNotEqualTo(index.of("tax", "A1"));
    assertThat(index.of("name", "ab", "c")).isNotEqualTo(index.of("name", "a", "bc"));
    assertThat(index.of("name", "a", "b")).isNotEqualTo(index.of("name", "a\0b"));
  }
}
