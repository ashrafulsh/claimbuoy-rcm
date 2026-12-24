package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AlertRunbookTest {

  private static final Path GRAFANA = PinnedImages.REPOSITORY.resolve("deploy/grafana");
  private static final List<String> PARTS =
      List.of(
          "What people see",
          "How to confirm it",
          "First action",
          "How to know it is over",
          "Whom to tell");

  @TestFactory
  Stream<DynamicTest> everyAlertLeadsToARunbookWithEachPart() throws IOException {
    return alerts().stream()
        .map(
            alert ->
                DynamicTest.dynamicTest(
                    String.valueOf(alert.get("title")),
                    () -> {
                      Object runbook = ((Map<?, ?>) alert.get("labels")).get("runbook");
                      Path file = PinnedImages.REPOSITORY.resolve(String.valueOf(runbook));
                      assertThat(file).isRegularFile();
                      assertThat(Files.readAllLines(file))
                          .containsAll(PARTS.stream().map("## "::concat).toList());
                    }));
  }

  @Test
  void eachAlertHasANameOfItsOwn() throws IOException {
    assertThat(alerts()).hasSizeGreaterThanOrEqualTo(4);
    assertThat(alerts()).extracting(alert -> alert.get("uid")).doesNotHaveDuplicates();
  }

  @TestFactory
  Stream<DynamicTest> everyPanelAsksSomething() throws IOException {
    List<Path> files;
    try (Stream<Path> found = Files.list(GRAFANA.resolve("dashboards"))) {
      files = found.sorted().toList();
    }
    assertThat(files).hasSize(3);
    return files.stream()
        .map(
            file ->
                DynamicTest.dynamicTest(
                    file.getFileName().toString(),
                    () -> {
                      JsonNode board = JsonMapper.shared().readTree(Files.readString(file));
                      assertThat(board.path("uid").asString()).startsWith("claimbuoy-");
                      assertThat(board.path("panels").values())
                          .isNotEmpty()
                          .allSatisfy(
                              panel ->
                                  assertThat(panel.at("/targets/0/expr").asString()).isNotBlank());
                    }));
  }

  private static List<Map<String, Object>> alerts() throws IOException {
    Map<String, List<Map<String, List<Map<String, Object>>>>> file =
        new Yaml().load(Files.readString(GRAFANA.resolve("alerts.yaml")));
    return file.get("groups").getFirst().get("rules");
  }
}
