package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import com.imsweb.x12.reader.X12Reader.FileType;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class NoLicensedTextTest {
  private static final int WORDS = 5;
  private static final Pattern NAME = Pattern.compile("<name>([^<]+)</name>");
  private static final Pattern BREAK = Pattern.compile("[^\\p{Alnum}]+");

  @Test
  void noFileCarriesWordsOfAGuide() throws Exception {
    Set<String> licensed = licensed();
    assertThat(licensed).hasSizeGreaterThan(500);
    List<String> found = new ArrayList<>();
    for (Path root : List.of(Path.of("src"), Path.of("../../docs/licensing"))) {
      try (Stream<Path> files = Files.walk(root)) {
        for (Path file : files.filter(Files::isRegularFile).toList()) {
          String text = Files.readString(file);
          runs(text).stream()
              .filter(licensed::contains)
              .map(words -> file + ": " + words)
              .forEach(found::add);
        }
      }
    }
    assertThat(found).isEmpty();
  }

  private static Set<String> licensed() throws Exception {
    URI jar = FileType.class.getProtectionDomain().getCodeSource().getLocation().toURI();
    Set<String> all = new HashSet<>();
    try (JarFile maps = new JarFile(Path.of(jar).toFile())) {
      for (var entry : maps.stream().filter(e -> e.getName().endsWith(".xml")).toList()) {
        String text = new String(maps.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        NAME.matcher(text).results().forEach(name -> all.addAll(runs(name.group(1))));
      }
    }
    return all;
  }

  private static List<String> runs(String text) {
    List<String> words =
        BREAK.splitAsStream(text.toLowerCase(Locale.ROOT)).filter(word -> !word.isEmpty()).toList();
    List<String> runs = new ArrayList<>();
    for (int i = 0; i + WORDS <= words.size(); i++) {
      runs.add(String.join(" ", words.subList(i, i + WORDS)));
    }
    return runs;
  }
}
