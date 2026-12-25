package io.claimbuoy.testkit;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.json.JsonMapper;

public final class PartnerContract {

  private static final Map<String, Object> CONTRACT = read();
  private static final SchemaRegistry SCHEMAS =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private PartnerContract() {}

  public static boolean has(String method, String path) {
    Map<String, Map<String, Object>> paths = part("paths");
    String plain = path.replaceFirst("\\?.*", "");
    return paths.entrySet().stream()
        .anyMatch(
            known ->
                known.getValue().containsKey(method.toLowerCase(Locale.ROOT))
                    && Pattern.matches(
                        Pattern.quote(known.getKey()).replaceAll("\\{[^}]+}", "\\\\E[^/]+\\\\Q"),
                        plain));
  }

  public static List<String> faults(String schema, String answer) {
    Map<String, Object> whole = new HashMap<>();
    whole.put("$ref", "#/components/schemas/" + schema);
    whole.put("components", part("components"));
    Schema wanted =
        SCHEMAS.getSchema(JsonMapper.shared().writeValueAsString(whole), InputFormat.JSON);
    return wanted
        .validate(
            answer,
            InputFormat.JSON,
            context -> context.executionConfig(checks -> checks.formatAssertionsEnabled(true)))
        .stream()
        .map(Object::toString)
        .toList();
  }

  private static Map<String, Object> read() {
    try (InputStream file =
        Files.newInputStream(PinnedImages.REPOSITORY.resolve("contracts/openapi/payersim.yaml"))) {
      return new Yaml(new SafeConstructor(new LoaderOptions())).load(file);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }

  @SuppressWarnings("unchecked")
  private static <T> T part(String name) {
    return (T) CONTRACT.get(name);
  }
}
