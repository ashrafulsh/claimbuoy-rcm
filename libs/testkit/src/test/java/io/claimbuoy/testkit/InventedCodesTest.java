package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InventedCodesTest {

  private static final Path ROOT = PinnedImages.REPOSITORY;
  private static final String WORD = "(?i:\\b(?:code|procedure)s?\\b)";
  private static final String BETWEEN = "[^0-9\\n]{1,20}?";
  private static final String PROCEDURE =
      "(?<![\\w.#:-])(?:[0-9]{5}|[A-V][0-9]{4}|[0-9]{4}[FMTU])(?![\\w.-])";
  private static final List<Pattern> REAL =
      List.of(
          Pattern.compile(WORD + BETWEEN + PROCEDURE),
          Pattern.compile(PROCEDURE + BETWEEN + WORD),
          Pattern.compile("(?<![\\w./-])[A-TV-Z][0-9][0-9A-Z]\\.[0-9A-Z]{1,4}(?![\\w.-])"));
  private static final Map<String, Pattern> SHAPES =
      Map.of(
          "PROCEDURE", Pattern.compile("ZZ[0-9]{3}"),
          "MODIFIER", Pattern.compile("Z[0-9]"),
          "DIAGNOSIS", Pattern.compile("ZZD[0-9]{2}"),
          "ADJUSTMENT_REASON", Pattern.compile("ZZ[0-9]{3}"),
          "REMARK", Pattern.compile("ZZN[0-9]{2}"),
          "CLAIM_STATUS_CATEGORY", Pattern.compile("ZZ[AFP][0-9]"),
          "CLAIM_STATUS", Pattern.compile("ZZS[0-9]{2}"),
          "SERVICE_TYPE", Pattern.compile("Z[A-Z]"),
          "PLACE_OF_SERVICE", Pattern.compile("Z[0-9]"),
          "AUTH_REASON", Pattern.compile("ZZR[0-9]{2}"));
  private static final Pattern SEED =
      Pattern.compile("\\('(%s)', '([^']*)'".formatted(String.join("|", SHAPES.keySet())));

  @Test
  void theRepositoryHoldsNoRealCode() throws IOException, InterruptedException {
    List<Path> files = repository();
    List<String> found = new ArrayList<>();
    for (Path file : files) {
      found.addAll(realCodesIn(file));
    }

    assertThat(files).hasSizeGreaterThan(500);
    assertThat(found).isEmpty();
  }

  @Test
  void codesThatLookRealAreFound(@TempDir Path folder) throws IOException {
    String procedure = "9" + "9999";
    String letter = "J" + "9999";
    String diagnosis = "Z" + "99.99";
    Path planted =
        Files.writeString(
            folder.resolve("planted.txt"),
            """
            procedure %s
            {"code": "%s"}
            the patient has %s today
            %s is the code
            code ZZ101 and procedure ZZ201 are ours, port 21400 has no such word
            """
                .formatted(procedure, letter, diagnosis, procedure));

    assertThat(realCodesIn(planted))
        .extracting(finding -> finding.replaceFirst(".*planted.txt:([0-9]+).*", "$1"))
        .containsExactly("1", "2", "3", "4");
  }

  @Test
  void seedsHoldOnlyInventedShapes() throws IOException {
    List<String> wrong = new ArrayList<>();
    var seeded = SEED.matcher(Files.readString(ROOT.resolve("deploy/demo/reference.sql")));
    int count = 0;
    while (seeded.find()) {
      if (seeded.group(2).startsWith("Demo ")) {
        continue;
      }
      count++;
      if (!SHAPES.get(seeded.group(1)).matcher(seeded.group(2)).matches()) {
        wrong.add(seeded.group());
      }
    }
    try (Stream<Path> lists = Files.list(ROOT.resolve("e2e/files"))) {
      for (Path list : lists.filter(file -> file.toString().endsWith(".csv")).toList()) {
        Files.readAllLines(list).stream()
            .skip(1)
            .map(line -> line.substring(0, line.indexOf(',')))
            .filter(code -> !SHAPES.get("PROCEDURE").matcher(code).matches())
            .forEach(code -> wrong.add(list.getFileName() + " " + code));
      }
    }

    assertThat(count).isGreaterThan(40);
    assertThat(wrong).isEmpty();
  }

  private static List<String> realCodesIn(Path file) throws IOException {
    List<String> found = new ArrayList<>();
    try {
      List<String> lines = Files.readAllLines(file);
      for (int number = 0; number < lines.size(); number++) {
        for (Pattern real : REAL) {
          var match = real.matcher(lines.get(number));
          if (match.find()) {
            found.add(file + ":" + (number + 1) + " " + match.group());
          }
        }
      }
    } catch (MalformedInputException picture) {
      return List.of();
    }
    return found;
  }

  private static List<Path> repository() throws IOException, InterruptedException {
    Process git =
        new ProcessBuilder("/usr/bin/git", "ls-files", "--cached", "--others", "--exclude-standard")
            .directory(ROOT.toFile())
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start();
    List<Path> files =
        git.inputReader().lines().map(ROOT::resolve).filter(Files::isRegularFile).toList();
    assertThat(git.waitFor()).isZero();
    return files;
  }
}
