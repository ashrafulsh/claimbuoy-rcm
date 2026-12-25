package io.claimbuoy.redaction;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.classic.spi.ThrowableProxy;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.event.KeyValuePair;
import org.slf4j.helpers.MessageFormatter;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

public final class SafeLogFormat implements StructuredLogFormatter<ILoggingEvent> {

  private static final String OWN = "io.claimbuoy.";
  private static final Set<String> FIELDS =
      Set.of(
          "actor",
          "channel",
          "consumer",
          "failure",
          "letter",
          "measure",
          "patients",
          "place",
          "practices",
          "queue",
          "reason",
          "roles",
          "roles_before",
          "schedule",
          "subject",
          "tenant",
          "topic");
  private static final int FRAMES = 30;

  private final JsonWriter<ILoggingEvent> lines;

  public SafeLogFormat(Environment environment) {
    String service = environment.getProperty("spring.application.name", "unnamed");
    lines =
        JsonWriter.<ILoggingEvent>of(
                line -> {
                  line.add("time", ILoggingEvent::getInstant);
                  line.add("level", event -> event.getLevel().toString());
                  line.add("service", service);
                  line.add("logger", ILoggingEvent::getLoggerName);
                  line.add("thread", ILoggingEvent::getThreadName);
                  line.add("message", SafeLogFormat::message);
                  line.add("trace_id", event -> event.getMDCPropertyMap().get("traceId"))
                      .whenHasLength();
                  line.add("span_id", event -> event.getMDCPropertyMap().get("spanId"))
                      .whenHasLength();
                  line.add("tenant_id", event -> event.getMDCPropertyMap().get("tenant_id"))
                      .whenHasLength();
                  line.from(SafeLogFormat::fields).usingPairs(Map::forEach);
                  line.add("error", SafeLogFormat::error).whenHasLength();
                })
            .withNewLineAtEnd();
  }

  @Override
  public String format(ILoggingEvent event) {
    return lines.writeToString(event);
  }

  private static String message(ILoggingEvent event) {
    if (!isOwn(event) || event.getArgumentArray() == null) {
      String text = String.valueOf(event.getFormattedMessage());
      return Masks.masked(isOwn(event) ? text : Masks.withoutQueries(text));
    }
    Object[] shown =
        Stream.of(event.getArgumentArray())
            .map(value -> isHarmless(value) ? value : Masks.MASK)
            .toArray();
    return Masks.masked(MessageFormatter.basicArrayFormat(event.getMessage(), shown));
  }

  private static boolean isHarmless(Object value) {
    return switch (value) {
      case null -> true;
      case Number _, Boolean _, UUID _, Enum<?> _, Instant _, Duration _, Class<?> _ -> true;
      default -> false;
    };
  }

  private static Map<String, String> fields(ILoggingEvent event) {
    Map<String, String> shown = new TreeMap<>();
    if (isOwn(event) && event.getKeyValuePairs() != null) {
      for (KeyValuePair pair : event.getKeyValuePairs()) {
        if (FIELDS.contains(pair.key)) {
          shown.put(pair.key, Masks.masked(String.valueOf(pair.value)));
        }
      }
    }
    return shown;
  }

  private static String error(ILoggingEvent event) {
    StringBuilder text = new StringBuilder();
    for (IThrowableProxy cause = event.getThrowableProxy();
        cause != null;
        cause = cause.getCause()) {
      text.append(text.isEmpty() ? "" : "\ncaused by ").append(cause.getClassName());
      if (cause instanceof ThrowableProxy known
          && known.getThrowable() instanceof SQLException database) {
        text.append(" SQLSTATE ").append(database.getSQLState());
      }
      StackTraceElementProxy[] frames = cause.getStackTraceElementProxyArray();
      int own = Math.min(frames.length - cause.getCommonFrames(), FRAMES);
      for (int frame = 0; frame < own; frame++) {
        text.append("\n  ").append(frames[frame].getSTEAsString());
      }
    }
    return text.toString();
  }

  private static boolean isOwn(ILoggingEvent event) {
    return event.getLoggerName().startsWith(OWN);
  }
}
