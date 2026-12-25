package io.claimbuoy.platform.audit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

public final class Anchors {

  private record Day(List<AuditVerifier.Anchor> chains) {}

  private static final String ENDING = ".json";
  private static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .build();

  private final Path folder;

  public Anchors(String folder) {
    this.folder = folder.isBlank() ? null : Path.of(folder);
  }

  public boolean isKept() {
    return folder != null;
  }

  public boolean has(LocalDate day) {
    return Files.exists(file(day));
  }

  public List<AuditVerifier.Anchor> all() {
    if (folder == null || Files.notExists(folder)) {
      return List.of();
    }
    Set<AuditVerifier.Anchor> all = new LinkedHashSet<>();
    try (Stream<Path> files = Files.list(folder)) {
      files
          .filter(file -> file.getFileName().toString().endsWith(ENDING))
          .sorted()
          .forEach(file -> all.addAll(read(file)));
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
    return List.copyOf(all);
  }

  public void write(LocalDate day, List<AuditVerifier.Anchor> chains) {
    try {
      Path draft = Files.createTempFile(folder, "." + day, ".draft");
      try {
        Files.write(
            draft,
            JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(new Day(chains)),
            StandardOpenOption.WRITE,
            StandardOpenOption.SYNC);
        Files.createLink(file(day), draft);
      } finally {
        Files.delete(draft);
      }
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  private Path file(LocalDate day) {
    return folder.resolve(day + ENDING);
  }

  private static List<AuditVerifier.Anchor> read(Path file) {
    try {
      List<AuditVerifier.Anchor> chains = JSON.readValue(file, Day.class).chains();
      if (chains == null
          || chains.stream()
              .anyMatch(
                  anchor ->
                      anchor == null
                          || anchor.service() == null
                          || anchor.tenant() == null
                          || anchor.hash() == null)) {
        throw new IllegalStateException("the anchor " + file + " is not complete");
      }
      return chains;
    } catch (JacksonException broken) {
      throw new IllegalStateException("the anchor " + file + " cannot be read", broken);
    }
  }
}
