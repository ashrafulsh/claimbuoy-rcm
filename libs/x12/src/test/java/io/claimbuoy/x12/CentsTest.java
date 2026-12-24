package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CentsTest {
  @ParameterizedTest
  @CsvSource({
    "150,15000",
    "80.01,8001",
    "80.1,8010",
    "-1.25,-125",
    "-0,0",
    ".5,50",
    "-.05,-5",
    "7.,700",
    "80.0100,8001",
    "0000000012,1200",
    "9999999999.99,999999999999"
  })
  void reads(String text, long cents) {
    assertThat(Cents.parse(text)).isEqualTo(cents);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "-",
        ".",
        "1E9",
        "+5",
        "1,000",
        " 5",
        "5 ",
        "0.001",
        "10000000000",
        "9999999999999999999",
        "١٢",
        "１",
        "NaN",
        "0x10",
        "1.2.3",
        "--1"
      })
  void refuses(String text) {
    assertThatThrownBy(() -> Cents.parse(text)).isInstanceOf(ArithmeticException.class);
  }

  @ParameterizedTest
  @CsvSource({"15000,150", "8001,80.01", "8010,80.10", "-125,-1.25", "0,0", "-5,-0.05", "50,0.50"})
  void writes(long cents, String text) {
    assertThat(Cents.format(cents)).isEqualTo(text);
    assertThat(Cents.parse(text)).isEqualTo(cents);
  }
}
