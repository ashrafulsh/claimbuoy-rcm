package io.claimbuoy.edi.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExchangeSignatureTest {

  private static final String MADE_WITH =
      """
      printf '1700000000\\nGET\\n/mailbox/x/out\\n%s' "$(printf '' | sha256sum | cut -d' ' -f1)" |
        openssl dgst -sha256 -hmac demo-key
      """;
  private static final String EXPECTED =
      "v1=275da66b4e94f6f481986c41521b5d2475bfba87b6c72077cb521b3746a64cd7";
  private static final String EMPTY =
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

  @Test
  void equalsTheOneOfOpenssl() {
    assertThat(ExchangeSignature.of("demo-key", "1700000000", "GET", "/mailbox/x/out", EMPTY))
        .as(MADE_WITH)
        .isEqualTo(EXPECTED);
  }

  @ParameterizedTest
  @CsvSource({
    "other-key, 1700000000, GET,  /mailbox/x/out",
    "demo-key,  1700000001, GET,  /mailbox/x/out",
    "demo-key,  1700000000, POST, /mailbox/x/out",
    "demo-key,  1700000000, GET,  /mailbox/x/out2"
  })
  void changesWithEveryPart(String key, String time, String method, String path) {
    assertThat(ExchangeSignature.of(key, time, method, path, EMPTY)).isNotEqualTo(EXPECTED);
  }

  @Test
  void changesWithTheBody() {
    assertThat(
            ExchangeSignature.of(
                "demo-key", "1700000000", "GET", "/mailbox/x/out", EMPTY.replace('e', 'f')))
        .isNotEqualTo(EXPECTED);
  }
}
