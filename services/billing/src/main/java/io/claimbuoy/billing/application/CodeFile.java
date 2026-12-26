package io.claimbuoy.billing.application;

import static io.claimbuoy.billing.application.RowFile.require;

import io.claimbuoy.billing.domain.CodeRow;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;

final class CodeFile {

  private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9.-]{0,19}");
  private static final Pattern UNITS = Pattern.compile("[0-9]{1,5}");
  private static final Pattern DAY = Pattern.compile("[12][0-9]{3}-[0-9]{2}-[0-9]{2}");
  private static final Pattern HIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\n\\r\\t]]");
  private static final Pattern ROLE = Pattern.compile("ACCEPTED|REJECTED|PENDING|FINALIZED");
  private static final int LONGEST_DESCRIPTION = 500;

  private CodeFile() {}

  static RowFile<CodeRow> of(CodeSet.Kind kind, InputStream content) {
    return new RowFile<>(header(kind), (line, row) -> read(kind, line, row), content);
  }

  private static CodeRow read(CodeSet.Kind kind, long line, List<String> row) {
    return switch (kind) {
      case PAIR_EDIT ->
          new CodeRow.Pair(
              line,
              code(row.get(0), "column_one"),
              code(row.get(1), "column_two"),
              flag(row.get(2)),
              days(row.get(3), row.get(4)));
      case UNIT_EDIT ->
          new CodeRow.Units(line, code(row.get(0), "code"), units(row.get(1)), basis(row.get(2)));
      case CLAIM_STATUS_CATEGORY ->
          new CodeRow.Entry(
              line,
              code(row.get(0), "code"),
              description(row.get(1)),
              days(row.get(2), row.get(3)),
              role(row.get(4)));
      default ->
          new CodeRow.Entry(
              line,
              code(row.get(0), "code"),
              description(row.get(1)),
              days(row.get(2), row.get(3)));
    };
  }

  private static List<String> header(CodeSet.Kind kind) {
    return switch (kind) {
      case PAIR_EDIT ->
          List.of("column_one", "column_two", "modifier_allowed", "effective_from", "effective_to");
      case UNIT_EDIT -> List.of("code", "max_units", "basis");
      case CLAIM_STATUS_CATEGORY ->
          List.of("code", "description", "effective_from", "effective_to", "role");
      default -> List.of("code", "description", "effective_from", "effective_to");
    };
  }

  static String code(String text, String column) {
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

  private static CategoryRole role(String text) {
    return CategoryRole.valueOf(
        require(
            ROLE.matcher(text).matches(),
            text,
            "role is ACCEPTED, REJECTED, PENDING or FINALIZED."));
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
      throw new RowFile.Wrong(detail);
    }
  }
}
