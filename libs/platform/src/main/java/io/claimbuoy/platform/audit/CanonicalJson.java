package io.claimbuoy.platform.audit;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class CanonicalJson {

  private static final DateTimeFormatter MICROSECONDS =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC);
  private static final int LARGEST_SCALE = 1000;

  private CanonicalJson() {}

  public static String of(Object value) {
    StringBuilder text = new StringBuilder();
    write(value, text);
    return text.toString();
  }

  private static void write(Object value, StringBuilder text) {
    switch (value) {
      case null -> text.append("null");
      case Boolean flag -> text.append(flag.booleanValue());
      case Number number -> text.append(plain(number));
      case Instant moment -> quote(MICROSECONDS.format(moment), text);
      case String string -> quote(stored(string), text);
      case List<?> items -> {
        String separator = "";
        text.append('[');
        for (Object item : items) {
          write(item, text.append(separator));
          separator = ",";
        }
        text.append(']');
      }
      case Map<?, ?> fields -> {
        Map<String, Object> sorted = new TreeMap<>();
        fields.forEach((name, field) -> sorted.put((String) name, field));
        String separator = "";
        text.append('{');
        for (Map.Entry<String, Object> field : sorted.entrySet()) {
          quote(stored(field.getKey()), text.append(separator));
          write(field.getValue(), text.append(':'));
          separator = ",";
        }
        text.append('}');
      }
      default ->
          throw new IllegalArgumentException(value.getClass() + " has no spelling in the chain");
    }
  }

  private static String plain(Number number) {
    BigDecimal value = new BigDecimal(number.toString());
    if (Math.abs((long) value.scale()) > LARGEST_SCALE) {
      throw new IllegalArgumentException("a number of the chain has at most 1000 places");
    }
    return value.stripTrailingZeros().toPlainString();
  }

  static String stored(String text) {
    return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
  }

  private static void quote(String string, StringBuilder text) {
    text.append('"');
    for (int i = 0; i < string.length(); i++) {
      char letter = string.charAt(i);
      switch (letter) {
        case '"' -> text.append("\\\"");
        case '\\' -> text.append("\\\\");
        case '\b' -> text.append("\\b");
        case '\f' -> text.append("\\f");
        case '\n' -> text.append("\\n");
        case '\r' -> text.append("\\r");
        case '\t' -> text.append("\\t");
        default -> {
          if (letter < ' ') {
            text.append("\\u%04x".formatted((int) letter));
          } else {
            text.append(letter);
          }
        }
      }
    }
    text.append('"');
  }
}
