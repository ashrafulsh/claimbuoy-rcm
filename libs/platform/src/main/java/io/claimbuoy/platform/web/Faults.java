package io.claimbuoy.platform.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class Faults {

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
    int length = value == null ? 0 : value.strip().length();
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
        !value.isEmpty() && value.length() <= longest,
        pointer,
        "Write 1 to %d characters.".formatted(longest));
  }

  public Faults matches(String value, Pattern form, String pointer, String detail) {
    return unless(value != null && form.matcher(value).matches(), pointer, detail);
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
