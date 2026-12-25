package io.claimbuoy.edi.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class FileIdTest {

  private static final Instant NOW = Instant.parse("2026-12-25T13:00:00Z");

  @Test
  void aLaterFileHasAGreaterId() {
    List<String> ids =
        IntStream.range(0, 200)
            .mapToObj(millis -> FileId.at(NOW.plusMillis(millis)).toString())
            .toList();

    assertThat(ids).isSorted().doesNotHaveDuplicates();
  }

  @Test
  void theIdIsOfTheSameKindAsTheOnesOfTheDatabase() {
    UUID id = FileId.at(NOW);

    assertThat(id.version()).isEqualTo(7);
    assertThat(id.variant()).isEqualTo(2);
    assertThat(id).isNotEqualTo(FileId.at(NOW));
  }
}
