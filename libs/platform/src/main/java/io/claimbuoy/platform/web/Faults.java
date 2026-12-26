package io.claimbuoy.platform.web;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class Faults {

  private static final String USUAL_DAYS = "Choose a day from 1990 to 2199.";

  private final List<Problems.Fault> found = new ArrayList<>();

  public Faults unless(boolean right, String pointer, String detail) {
    if (!right) {
      found.add(new Problems.Fault(pointer, detail));
    }
    return this;
  }

  public Faults text(String value, String pointer, int shortest, int longest) {
    if (value != null && value.indexOf('\0') >= 0) {
      throw Problems.textInvalid();
    }
    int length = value == null ? 0 : characters(value.strip());
    return unless(
        length >= shortest && length <= longest && value.equals(value.strip()),
        pointer,
        "Write %d to %d characters without a space at the ends.".formatted(shortest, longest));
  }

  public Faults search(String value, String pointer, int longest) {
    if (value.indexOf('\0') >= 0) {
      throw Problems.textInvalid();
    }
    return unless(
        !value.isEmpty() && characters(value) <= longest,
        pointer,
        "Write 1 to %d characters.".formatted(longest));
  }

  private static int characters(String value) {
    return value.codePointCount(0, value.length());
  }

  public Faults matches(String value, Pattern form, String pointer, String detail) {
    return unless(value != null && form.matcher(value).matches(), pointer, detail);
  }

  public Faults days(LocalDate first, LocalDate last) {
    return days(first, last, "#");
  }

  public Faults days(LocalDate first, LocalDate last, String at) {
    return unless(first != null, at + "/firstDay", "Choose the first day.")
        .unless(isUsual(first), at + "/firstDay", USUAL_DAYS)
        .unless(isUsual(last), at + "/lastDay", USUAL_DAYS)
        .unless(
            first == null || last == null || !last.isBefore(first),
            at + "/lastDay",
            "The last day is before the first day.");
  }

  private static boolean isUsual(LocalDate day) {
    return day == null || (day.getYear() >= 1990 && day.getYear() <= 2199);
  }

  public static boolean isInCalendar(LocalDate day) {
    return day == null || (day.getYear() >= 1 && day.getYear() <= 9999);
  }

  public Faults list(List<?> values, String pointer, int fewest, int most) {
    return unless(
        values != null
            && values.size() >= fewest
            && values.size() <= most
            && values.stream().allMatch(Objects::nonNull),
        pointer,
        fewest == 0 ? "Send a list. It may be empty." : "Choose at least one.");
  }

  public void raise() {
    if (!found.isEmpty()) {
      throw Problems.faults("fields-invalid", "Some fields are not right.", found);
    }
  }
}
