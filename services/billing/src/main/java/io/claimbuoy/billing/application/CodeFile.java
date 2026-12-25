package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.CodeRow;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.CodeSet.BadRow;
import io.claimbuoy.billing.domain.Days;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class CodeFile {

  private static final class Wrong extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Wrong(String detail) {
      super(detail, null, false, false);
    }
  }

  static final int MOST_BAD_ROWS = 100;
  static final long MOST_BYTES = 200L * 1024 * 1024;
  static final int SLICE = 20_000;

  private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9.-]{0,19}");
  private static final Pattern UNITS = Pattern.compile("[0-9]{1,5}");
  private static final Pattern DAY = Pattern.compile("[12][0-9]{3}-[0-9]{2}-[0-9]{2}");
  private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\n\\r\\t]]");
  private static final int LONGEST_DESCRIPTION = 500;

  private final CodeSet.Kind kind;
  private final CsvFile file;
  private final List<BadRow> bad = new ArrayList<>();
  private long rows;

  CodeFile(CodeSet.Kind kind, InputStream content) {
    this.kind = kind;
    this.file = new CsvFile(content, MOST_BYTES);
  }

  long rows() {
    return rows;
  }

  List<BadRow> bad() {
    return bad;
  }

  void refuse(List<BadRow> more) {
    more.stream().limit((long) MOST_BAD_ROWS - bad.size()).forEach(bad::add);
  }

  void read(Consumer<List<CodeRow>> slices) {
    try {
      List<String> header = file.row();
      if (!header().equals(header)) {
        bad.add(new BadRow(1L, "The first line has to be " + String.join(",", header()) + "."));
        return;
      }
      List<CodeRow> slice = new ArrayList<>(SLICE);
      for (List<String> row = file.row(); row != null; row = file.row()) {
        CodeRow read = checked(row);
        if (bad.size() == MOST_BAD_ROWS) {
          return;
        }
        if (bad.isEmpty()) {
          slice.add(read);
        }
        if (slice.size() == SLICE) {
          slices.accept(List.copyOf(slice));
          slice.clear();
        }
      }
      if (rows == 0) {
        bad.add(new BadRow(1L, "The file has no rows."));
      } else if (bad.isEmpty() && !slice.isEmpty()) {
        slices.accept(List.copyOf(slice));
      }
    } catch (CsvFile.Unreadable broken) {
      bad.add(new BadRow(broken.line(), broken.getMessage()));
    }
  }

  private CodeRow checked(List<String> row) {
    rows++;
    try {
      if (row.size() != header().size()) {
        throw new Wrong("This line needs " + header().size() + " columns.");
      }
      return switch (kind) {
        case PAIR_EDIT ->
            new CodeRow.Pair(
                file.line(),
                code(row.get(0), "column_one"),
                code(row.get(1), "column_two"),
                flag(row.get(2)),
                days(row.get(3), row.get(4)));
        case UNIT_EDIT ->
            new CodeRow.Units(
                file.line(), code(row.get(0), "code"), units(row.get(1)), basis(row.get(2)));
        default ->
            new CodeRow.Entry(
                file.line(),
                code(row.get(0), "code"),
                description(row.get(1)),
                days(row.get(2), row.get(3)));
      };
    } catch (Wrong wrong) {
      bad.add(new BadRow(file.line(), wrong.getMessage()));
      return null;
    }
  }

  private List<String> header() {
    return switch (kind) {
      case PAIR_EDIT ->
          List.of("column_one", "column_two", "modifier_allowed", "effective_from", "effective_to");
      case UNIT_EDIT -> List.of("code", "max_units", "basis");
      default -> List.of("code", "description", "effective_from", "effective_to");
    };
  }

  private static String code(String text, String column) {
    return require(
        CODE.matcher(text).matches(),
        text,
        column + " needs 1 to 20 capital letters, digits, dots or dashes.");
  }

  private static String description(String text) {
    String description = text.strip();
    return require(
        !description.isEmpty()
            && description.length() <= LONGEST_DESCRIPTION
            && !HIDDEN.matcher(description).find(),
        description,
        "description needs 1 to 500 readable characters.");
  }

  private static boolean flag(String text) {
    return require(text.equals("0") || text.equals("1"), text, "modifier_allowed is 0 or 1.")
        .equals("1");
  }

  private static int units(String text) {
    return Integer.parseInt(
        require(UNITS.matcher(text).matches(), text, "max_units is a whole number up to 99999."));
  }

  private static CodeRow.Basis basis(String text) {
    return CodeRow.Basis.valueOf(
        require(text.equals("LINE") || text.equals("DAY"), text, "basis is LINE or DAY."));
  }

  private static Days days(String from, String to) {
    LocalDate first = day(from, "effective_from");
    LocalDate last = to.isEmpty() ? null : day(to, "effective_to");
    require(Days.areInOrder(first, last), to, "effective_to is before effective_from.");
    return new Days(first, last);
  }

  private static LocalDate day(String text, String column) {
    String detail = column + " needs a date such as 2026-07-01.";
    try {
      return LocalDate.parse(require(DAY.matcher(text).matches(), text, detail));
    } catch (DateTimeParseException wrong) {
      throw new Wrong(detail);
    }
  }

  private static String require(boolean right, String value, String detail) {
    if (!right) {
      throw new Wrong(detail);
    }
    return value;
  }
}
