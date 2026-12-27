package io.claimbuoy.platform.web;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.ErrorResponseException;

class FaultsTest {

  private static final String SIGN = Character.toString(0x1F600);

  @Test
  void aSignOutsideTheFirstPlaneIsOneCharacter() {
    assertThatCode(() -> new Faults().search(SIGN.repeat(3), "#/q", 3).raise())
        .doesNotThrowAnyException();
    assertThatCode(() -> new Faults().text(SIGN.repeat(3), "#/name", 1, 3).raise())
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> new Faults().search(SIGN.repeat(4), "#/q", 3).raise())
        .isInstanceOf(ErrorResponseException.class);
    assertThatThrownBy(() -> new Faults().text(SIGN.repeat(4), "#/name", 1, 3).raise())
        .isInstanceOf(ErrorResponseException.class);
  }
}
