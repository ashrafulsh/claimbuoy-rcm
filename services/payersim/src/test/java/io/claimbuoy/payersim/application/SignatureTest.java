package io.claimbuoy.payersim.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SignatureTest {

  static final String MADE_WITH =
      """
      printf '1700000000\\nGET\\n/mailbox/x/out\\n%s' "$(printf '' | openssl dgst -sha256 -r | cut -d' ' -f1)" |
        openssl dgst -sha256 -hmac demo-key
      """;

  private static final String EXPECTED =
      "v1=275da66b4e94f6f481986c41521b5d2475bfba87b6c72077cb521b3746a64cd7";
  private static final String EMPTY = Signature.sha256(new byte[0]);

  @Test
  void equalsTheOneOfOpenssl() {
    assertThat(Signature.of("demo-key", "1700000000", "GET", "/mailbox/x/out", EMPTY))
        .as(MADE_WITH)
        .isEqualTo(EXPECTED);
    assertThat(Signature.isRight(EXPECTED, EXPECTED)).isTrue();
    assertThat(Signature.isRight(EXPECTED, null)).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
    "other-key, 1700000000, GET,  /mailbox/x/out,  ''",
    "demo-key,  1700000001, GET,  /mailbox/x/out,  ''",
    "demo-key,  1700000000, POST, /mailbox/x/out,  ''",
    "demo-key,  1700000000, GET,  /mailbox/x/out2, ''",
    "demo-key,  1700000000, GET,  /mailbox/x/out,  a"
  })
  void changesWithEveryPart(String key, String time, String method, String path, String body) {
    String signature = Signature.of(key, time, method, path, Signature.sha256(body.getBytes()));

    assertThat(Signature.isRight(EXPECTED, signature)).isFalse();
  }
}
