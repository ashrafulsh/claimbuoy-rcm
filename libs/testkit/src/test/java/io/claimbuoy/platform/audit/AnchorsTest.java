package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AnchorsTest {

  private static final LocalDate MONDAY = LocalDate.of(2027, 1, 4);

  private final AuditVerifier.Anchor first =
      new AuditVerifier.Anchor("billing", UUID.randomUUID(), 7, "ab".repeat(32));
  private final AuditVerifier.Anchor second =
      new AuditVerifier.Anchor("edi", UUID.randomUUID(), 1, "cd".repeat(32));

  @TempDir private Path folder;

  @Test
  void theAnchorsOfEveryDayAreReadOnce() {
    Anchors anchors = new Anchors(folder.toString());

    anchors.write(MONDAY, List.of(first));
    anchors.write(MONDAY.plusDays(1), List.of(first, second));

    assertThat(anchors.has(MONDAY)).isTrue();
    assertThat(anchors.has(MONDAY.minusDays(1))).isFalse();
    assertThat(anchors.all()).containsExactly(first, second);
  }

  @Test
  void aWrittenDayIsNeverReplaced() throws IOException {
    Anchors anchors = new Anchors(folder.toString());
    anchors.write(MONDAY, List.of(first));

    assertThatThrownBy(() -> anchors.write(MONDAY, List.of(second)))
        .isInstanceOf(UncheckedIOException.class);

    assertThat(anchors.all()).containsExactly(first);
    try (Stream<Path> files = Files.list(folder)) {
      assertThat(files).containsExactly(folder.resolve("2027-01-04.json"));
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "{",
        "{}",
        "{\"chains\": [null]}",
        "{\"chains\": [{\"service\": \"billing\", \"seq\": 1, \"hash\": \"ab\"}]}",
        "{\"chains\": [], \"more\": 1}"
      })
  void aDamagedFileIsNotTakenForNoAnchor(String content) throws IOException {
    Files.writeString(folder.resolve("2027-01-04.json"), content);

    assertThatThrownBy(() -> new Anchors(folder.toString()).all())
        .hasMessageContaining("2027-01-04.json");
  }

  @Test
  void withoutAFolderThereAreNone() {
    assertThat(new Anchors("").all()).isEmpty();
    assertThat(new Anchors("").isKept()).isFalse();
    assertThat(new Anchors(folder.resolve("missing").toString()).all()).isEmpty();
  }
}
