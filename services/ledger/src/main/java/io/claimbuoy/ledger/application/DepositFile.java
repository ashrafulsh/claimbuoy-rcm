package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.DepositStore.Fresh;
import io.claimbuoy.ledger.application.Deposits.BadRow;
import io.claimbuoy.platform.files.CsvFile;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

record DepositFile(List<Fresh> rows, List<BadRow> bad) {

  private static final List<String> HEADER = List.of("date", "amount", "reference");
  private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,8}(\\.[0-9]{1,2})?");
  private static final long MOST_BYTES = 1024 * 1024;
  private static final int MOST_ROWS = 5_000;
  private static final int MOST_BAD_ROWS = 100;

  static DepositFile read(InputStream content, LocalDate today) {
    CsvFile file = new CsvFile(content, MOST_BYTES);
    List<Fresh> rows = new ArrayList<>();
    List<BadRow> bad = new ArrayList<>();
    try {
      if (!HEADER.equals(file.row())) {
        return wrong(1, "The first line has to be " + String.join(",", HEADER) + ".");
      }
      for (List<String> row = file.row();
          row != null && bad.size() < MOST_BAD_ROWS;
          row = file.row()) {
        if (rows.size() + bad.size() == MOST_ROWS) {
          return wrong(file.line(), "A file has at most 5,000 rows.");
        }
        String fault = "This line needs 3 columns.";
        if (row.size() == HEADER.size()) {
          Fresh read = new Fresh(day(row.get(0)), cents(row.get(1)), row.get(2));
          fault = fault(read, today);
          rows.add(read);
        }
        if (fault != null) {
          bad.add(new BadRow(file.line(), fault));
        }
      }
    } catch (CsvFile.Unreadable broken) {
      return wrong(broken.line(), broken.getMessage());
    }
    return rows.isEmpty() && bad.isEmpty()
        ? wrong(1, "The file has no rows.")
        : new DepositFile(rows, bad);
  }

  private static String fault(Fresh row, LocalDate today) {
    if (!row.hasDay(today)) {
      return "date is a day such as 2026-07-31, today or earlier.";
    }
    if (!row.hasCents()) {
      return "amount is a number such as 1234.50, from 0.01 to 99999999.99.";
    }
    return row.hasReference()
        ? null
        : "reference has 1 to 50 characters without a space at the ends.";
  }

  private static DepositFile wrong(long line, String detail) {
    return new DepositFile(List.of(), List.of(new BadRow(line, detail)));
  }

  private static long cents(String text) {
    return AMOUNT.matcher(text).matches()
        ? new BigDecimal(text).movePointRight(2).longValueExact()
        : 0;
  }

  private static LocalDate day(String text) {
    try {
      return LocalDate.parse(text);
    } catch (DateTimeException wrong) {
      return null;
    }
  }
}
