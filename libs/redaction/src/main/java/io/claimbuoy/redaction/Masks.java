package io.claimbuoy.redaction;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Masks {

  static final String MASK = "***";

  private static final Pattern SEGMENT =
      Pattern.compile("(?<![A-Za-z0-9])[A-Z][A-Z0-9]{1,2}[*|][^~\\r\\n]*");
  private static final Pattern QUERY = Pattern.compile("\\?[^\\s?=]{1,100}=\\S*");
  private static final Pattern PERSONAL =
      Pattern.compile(
          "(\\b[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\b)"
              + "|[\\w.+%-]{1,64}(?:@|%40)[\\w-]{1,63}(?:\\.[\\w-]{1,63}){1,4}"
              + "|(?<![A-Za-z0-9])(?:"
              + "[1-9][A-Za-z][A-Za-z0-9]\\d-?[A-Za-z][A-Za-z0-9]\\d-?[A-Za-z]{2}\\d{2}"
              + "|[A-Za-z]{1,4}[ -]?\\d{6,12}"
              + "|\\d{3}[ -]\\d{2}[ -]\\d{4}"
              + "|\\d{2}[ -]?\\d{7}"
              + "|\\d{10}"
              + "|\\(?\\d{3}\\)?[ .-]{1,2}\\d{3}[ .-]\\d{4}"
              + ")(?![A-Za-z0-9])");

  private Masks() {}

  static String masked(String text) {
    return PERSONAL
        .matcher(SEGMENT.matcher(text).replaceAll(MASK))
        .replaceAll(
            found -> found.group(1) == null ? MASK : Matcher.quoteReplacement(found.group(1)));
  }

  static String withoutQueries(String text) {
    return QUERY.matcher(text).replaceAll("?" + MASK);
  }
}
