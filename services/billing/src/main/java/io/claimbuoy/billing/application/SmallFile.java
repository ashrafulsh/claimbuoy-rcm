package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.platform.files.CsvFile;
import java.io.InputStream;
import java.util.List;
import java.util.function.BiConsumer;

record SmallFile(int rows, BadRow broken) {

  static final int MOST_ROWS = 5_000;

  private static final long MOST_BYTES = 1024 * 1024;

  static SmallFile read(
      InputStream content, List<String> header, BiConsumer<Long, List<String>> reader) {
    CsvFile file = new CsvFile(content, MOST_BYTES);
    int rows = 0;
    try {
      if (!header.equals(file.row())) {
        return broken(1, "The first line has to be " + String.join(",", header) + ".");
      }
      for (List<String> row = file.row(); row != null; row = file.row()) {
        if (++rows > MOST_ROWS) {
          return broken(file.line(), "A file has at most 5,000 rows. Nothing was loaded.");
        }
        reader.accept(file.line(), row);
      }
      return new SmallFile(rows, null);
    } catch (CsvFile.Unreadable wrong) {
      return broken(wrong.line(), wrong.getMessage() + " Nothing was loaded.");
    }
  }

  private static SmallFile broken(long line, String detail) {
    return new SmallFile(0, new BadRow(line, detail));
  }
}
