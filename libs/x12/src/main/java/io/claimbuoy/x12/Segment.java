package io.claimbuoy.x12;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

final class Segment {
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

  private static final Pattern COUNT = Pattern.compile("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");
  private static final Pattern SHARE = Pattern.compile("0?\\.[0-9]{1,8}|0|1(?:\\.0{1,8})?");

  static final class ValueException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final transient Segment segment;
    private final int element;

    private ValueException(Segment segment, int element) {
      super("element " + element, null, false, false);
      this.segment = segment;
      this.element = element;
    }

    Issue issue() {
      return new Issue(
          Issue.Type.VALUE_INVALID, segment.tag, segment.tag, segment.position, element, "");
    }
  }

  private final String tag;
  private final int position;
  private final List<List<String>> elements = new ArrayList<>();
  private final List<Repeat> repeats = new ArrayList<>(0);

  private record Repeat(int element, int occurrence, int component, String text) {}

  Segment(String tag, int position) {
    this.tag = tag;
    this.position = position;
  }

  void put(int element, int occurrence, int component, String text) {
    if (occurrence > 1) {
      repeats.add(new Repeat(element, occurrence, component, text));
      return;
    }
    while (elements.size() < element) {
      elements.add(new ArrayList<>(1));
    }
    List<String> parts = elements.get(element - 1);
    int wanted = Math.max(component, 1);
    while (parts.size() < wanted) {
      parts.add("");
    }
    parts.set(wanted - 1, text);
  }

  static Claim.Person person(Segment name, Segment facts) {
    return new Claim.Person(
        name.text(3),
        name.text(4),
        name.text(5),
        facts == null ? null : facts.date(2),
        facts == null ? "" : facts.text(3),
        null);
  }

  String tag() {
    return tag;
  }

  int position() {
    return position;
  }

  String raw(char elementMark, char componentMark, char repetitionMark) {
    StringBuilder raw = new StringBuilder(tag);
    for (int i = 0; i < elements.size(); i++) {
      raw.append(elementMark).append(String.join(String.valueOf(componentMark), elements.get(i)));
      int occurrence = 1;
      int component = 1;
      for (Repeat repeat : repeats) {
        if (repeat.element() == i + 1) {
          for (; occurrence < repeat.occurrence(); occurrence++) {
            raw.append(repetitionMark);
            component = 1;
          }
          for (; component < repeat.component(); component++) {
            raw.append(componentMark);
          }
          raw.append(repeat.text());
        }
      }
    }
    return raw.toString();
  }

  ValueException wrong(int element) {
    return new ValueException(this, element);
  }

  List<String> texts(int from, int to) {
    return IntStream.rangeClosed(from, to)
        .mapToObj(this::text)
        .filter(text -> !text.isEmpty())
        .toList();
  }

  boolean pair(int element, int amount) {
    if (text(element).isEmpty() != text(amount).isEmpty()) {
      throw wrong(text(element).isEmpty() ? element : amount);
    }
    return !text(element).isEmpty();
  }

  String text(int element) {
    return text(element, 1);
  }

  String text(int element, int component) {
    if (elements.size() < element || elements.get(element - 1).size() < component) {
      return "";
    }
    return elements.get(element - 1).get(component - 1);
  }

  boolean is(int element, String value) {
    return text(element).equals(value);
  }

  long cents(int element) {
    String text = text(element);
    if (text.isEmpty()) {
      return 0;
    }
    try {
      return Cents.parse(text);
    } catch (ArithmeticException e) {
      throw wrong(element);
    }
  }

  String count(int element) {
    String text = text(element);
    if (!text.isEmpty() && !COUNT.matcher(text).matches()) {
      throw wrong(element);
    }
    return text;
  }

  List<String> all(int element) {
    List<String> found = new ArrayList<>(texts(element, element));
    for (Repeat repeat : repeats) {
      if (repeat.element() == element && repeat.component() <= 1 && !repeat.text().isEmpty()) {
        found.add(repeat.text());
      }
    }
    return found;
  }

  BigDecimal share(int element) {
    String text = text(element);
    if (text.isEmpty()) {
      return null;
    }
    if (!SHARE.matcher(text).matches()) {
      throw wrong(element);
    }
    return new BigDecimal(text);
  }

  LocalDate from(int element) {
    return day(element, 0);
  }

  LocalDate to(int element) {
    return day(element, text(element).indexOf('-') + 1);
  }

  private LocalDate day(int element, int at) {
    String text = text(element);
    boolean two = text.length() == 17 && text.charAt(8) == '-';
    if (!two && text.length() != 8) {
      throw wrong(element);
    }
    try {
      return LocalDate.parse(text.substring(at, at + 8), DATE);
    } catch (DateTimeException e) {
      throw wrong(element);
    }
  }

  int number(int element) {
    return number(element, 1);
  }

  int number(int element, int component) {
    String text = text(element, component);
    if (text.isEmpty()) {
      return 0;
    }
    int value = 0;
    for (int i = 0; i < text.length(); i++) {
      int digit = text.charAt(i) - '0';
      if (digit < 0 || digit > 9 || i > 8) {
        throw wrong(element);
      }
      value = value * 10 + digit;
    }
    return value;
  }

  LocalDate date(int element) {
    String text = text(element);
    if (text.isEmpty()) {
      return null;
    }
    try {
      return LocalDate.parse(text, DATE);
    } catch (DateTimeException e) {
      throw wrong(element);
    }
  }

  LocalDate shortDate(int element) {
    try {
      return LocalDate.parse("20" + text(element), DATE);
    } catch (DateTimeException e) {
      throw wrong(element);
    }
  }

  LocalTime time(int element) {
    String text = text(element);
    try {
      return LocalTime.of(Integer.parseInt(text, 0, 2, 10), Integer.parseInt(text, 2, 4, 10));
    } catch (DateTimeException | NumberFormatException | IndexOutOfBoundsException e) {
      throw wrong(element);
    }
  }

  List<String> parts(int element, int from, int to) {
    List<String> found = new ArrayList<>();
    for (int i = from; i <= to; i++) {
      String text = text(element, i);
      if (!text.isEmpty()) {
        found.add(text);
      }
    }
    return found;
  }
}
