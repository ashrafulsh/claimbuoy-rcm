package io.claimbuoy.testkit;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class EventContract {

  private static final Path EVENTS = PinnedImages.REPOSITORY.resolve("contracts/events");
  private static final SchemaRegistry SCHEMAS =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private EventContract() {}

  public static List<String> faults(String destination, String event) {
    JsonNode read = JsonMapper.shared().readTree(event);
    String payload =
        "%s.v%s.schema.json"
            .formatted(read.path("eventType").asString(), read.path("schemaVersion").asString());
    return Stream.concat(
            faults(EVENTS.resolve("event.v1.schema.json"), read),
            faults(EVENTS.resolve(destination).resolve(payload), read.path("payload")))
        .toList();
  }

  private static Stream<String> faults(Path file, JsonNode content) {
    if (!Files.isRegularFile(file)) {
      return Stream.of("There is no schema " + EVENTS.relativize(file));
    }
    return schema(file)
        .validate(
            content.toString(),
            InputFormat.JSON,
            context -> context.executionConfig(checks -> checks.formatAssertionsEnabled(true)))
        .stream()
        .map(Object::toString);
  }

  private static Schema schema(Path file) {
    try {
      return SCHEMAS.getSchema(Files.readString(file), InputFormat.JSON);
    } catch (IOException unreadable) {
      throw new UncheckedIOException(unreadable);
    }
  }
}
