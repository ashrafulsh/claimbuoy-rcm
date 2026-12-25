package io.claimbuoy.edi.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FileNameTest {

  @Test
  void aNameIsOneLineOfAtMostTwoHundredSigns() {
    assertThat(FileName.shown("a\nb\u202ec\u0000")).isEqualTo("a?b?c?");
    assertThat(FileName.shown("  ")).isEqualTo("(no name)");
    assertThat(FileName.shown(null)).isEqualTo("(no name)");
    assertThat(FileName.shown("\ud83d\ude00".repeat(201)).codePointCount(0, 400)).isEqualTo(200);
  }
}
