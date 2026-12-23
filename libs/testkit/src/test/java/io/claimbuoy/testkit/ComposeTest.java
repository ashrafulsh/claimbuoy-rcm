package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.yaml.snakeyaml.Yaml;

class ComposeTest {

  private static final Path REPOSITORY = Path.of("../..");
  private static final Pattern LOCAL_PORT = Pattern.compile("127\\.0\\.0\\.1:(\\d+):\\d+");
  private static final Pattern MEBIBYTES = Pattern.compile("(\\d+)m");
  private static final String OUR_IMAGE = "claimbuoy/%s:local";

  @TestFactory
  Stream<DynamicTest> everyContainerIsConfined() throws IOException {
    return services().entrySet().stream()
        .map(
            service ->
                DynamicTest.dynamicTest(
                    service.getKey(), () -> assertConfined(service.getValue())));
  }

  @TestFactory
  Stream<DynamicTest> publishedPortIsTheOneTheServiceListensOn() throws IOException {
    return services().entrySet().stream()
        .filter(service -> OUR_IMAGE.formatted(service.getKey()).equals(image(service.getValue())))
        .map(
            service ->
                DynamicTest.dynamicTest(
                    service.getKey(),
                    () ->
                        assertThat(list(service.getValue(), "ports"))
                            .containsExactly(samePort(listeningPort(service.getKey())))));
  }

  @ParameterizedTest
  @CsvSource({"core, 4496", "search, 6224", "full, 7280"})
  void limitsAddUpToWhatTheStartScriptAsksFor(String profile, int mebibytes) throws IOException {
    int total =
        services().values().stream()
            .filter(service -> list(service, "profiles").contains(profile))
            .mapToInt(service -> firstNumber(MEBIBYTES, String.valueOf(service.get("mem_limit"))))
            .sum();

    assertThat(total).isEqualTo(mebibytes);
    assertThat(Files.readString(REPOSITORY.resolve("scripts/start.sh")))
        .contains("[" + profile + "]=" + mebibytes);
  }

  @Test
  void simulatorReachesNoStoreExceptItsDatabase() throws IOException {
    List<String> networks = list(services().get("payersim"), "networks");
    List<String> neighbours =
        services().entrySet().stream()
            .filter(
                service ->
                    list(service.getValue(), "networks").stream().anyMatch(networks::contains))
            .map(Map.Entry::getKey)
            .toList();

    assertThat(neighbours).containsExactlyInAnyOrder("payersim", "edi", "postgres", "toxiproxy");
  }

  private static void assertConfined(Map<String, Object> service) {
    assertThat(list(service, "ports"))
        .isNotEmpty()
        .allSatisfy(port -> assertThat(firstNumber(LOCAL_PORT, port)).isBetween(21400, 21450));
    assertThat(String.valueOf(service.get("mem_limit"))).matches(MEBIBYTES);
    assertThat(service).containsEntry("read_only", true);
    assertThat(list(service, "cap_drop")).containsExactly("ALL");
    assertThat(list(service, "security_opt")).contains("no-new-privileges:true");
    assertThat(String.valueOf(service.get("user"))).matches("[1-9][0-9]*:[0-9]+");
    assertThat(service).containsKey("healthcheck").doesNotContainKey("privileged");
    assertThat(image(service)).matches("\\$\\{[A-Z_]+_IMAGE}|claimbuoy/[a-z]+:local");
  }

  private static int firstNumber(Pattern pattern, String text) {
    Matcher matcher = pattern.matcher(text);
    assertThat(matcher.matches()).as("%s in the form %s", text, pattern).isTrue();
    return Integer.parseInt(matcher.group(1));
  }

  private static String samePort(Object port) {
    return "127.0.0.1:" + port + ":" + port;
  }

  private static Object listeningPort(String service) throws IOException {
    Path settings =
        REPOSITORY.resolve("services/" + service + "/src/main/resources/application.yaml");
    Map<String, Map<String, Object>> yaml = new Yaml().load(Files.readString(settings));
    return yaml.get("server").get("port");
  }

  private static String image(Map<String, Object> service) {
    return String.valueOf(service.get("image"));
  }

  private static List<String> list(Map<String, Object> service, String key) {
    return service.get(key) instanceof List<?> values
        ? values.stream().map(String::valueOf).toList()
        : List.of();
  }

  private static Map<String, Map<String, Object>> services() throws IOException {
    Map<String, Map<String, Map<String, Object>>> compose =
        new Yaml().load(Files.readString(REPOSITORY.resolve("deploy/compose/compose.yaml")));
    return compose.get("services");
  }
}
