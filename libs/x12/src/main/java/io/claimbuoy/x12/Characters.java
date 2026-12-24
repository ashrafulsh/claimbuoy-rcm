package io.claimbuoy.x12;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class Characters {
  private static final Pattern DELIMITERS = Pattern.compile("[*:^~]");
  private static final Pattern MARKS = Pattern.compile("\\p{M}+");
  private static final Pattern BASIC = Pattern.compile("[A-Z0-9 !\"&'()+,\\-./;?=]*");

  private Characters() {}

  static String optional(String field, String value, int min, int max) {
    if (value == null || value.isBlank()) {
      return "";
    }
    if (DELIMITERS.matcher(value).find()) {
      throw new ContentException(field, ContentException.Code.DELIMITER);
    }
    String folded =
        MARKS
            .matcher(Normalizer.normalize(value, Normalizer.Form.NFD))
            .replaceAll("")
            .toUpperCase(Locale.ROOT)
            .strip();
    if (folded.isEmpty()) {
      throw new ContentException(field, ContentException.Code.EMPTY);
    }
    if (!BASIC.matcher(folded).matches()) {
      throw new ContentException(field, ContentException.Code.CHARACTER);
    }
    if (folded.length() > max) {
      throw new ContentException(field, ContentException.Code.TOO_LONG);
    }
    if (folded.length() < min) {
      throw new ContentException(field, ContentException.Code.TOO_SHORT);
    }
    return folded;
  }

  static String required(String field, String value, int min, int max) {
    String text = optional(field, value, min, max);
    if (text.isEmpty()) {
      throw new ContentException(field, ContentException.Code.EMPTY);
    }
    return text;
  }
}
