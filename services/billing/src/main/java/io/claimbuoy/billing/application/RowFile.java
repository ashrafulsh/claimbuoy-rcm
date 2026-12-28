package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.platform.files.CsvFile;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class RowFile<R> {

  @FunctionalInterface
  interface RowReader<R> {
    R read(long line, List<String> row);
  }

  static final class Wrong extends RuntimeException {
    private static final long serialVersionUID = 1L;

    Wrong(String detail) {
      super(detail, null, false, false);
    }
  }

  static final int MOST_BAD_ROWS = 100;
  static final long MOST_BYTES = 200L * 1024 * 1024;
  static final int SLICE = 20_000;

  private final List<String> header;
  private final RowReader<R> reader;
  private final CsvFile file;
  private final List<BadRow> bad = new ArrayList<>();
  private long rows;

  RowFile(List<String> header, RowReader<R> reader, InputStream content) {
    this.header = header;
    this.reader = reader;
    this.file = new CsvFile(content, MOST_BYTES);
  }

  static String require(boolean right, String value, String detail) {
    if (!right) {
      throw new Wrong(detail);
    }
    return value;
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

  void read(Consumer<List<R>> slices) {
    try {
      if (!header.equals(file.row())) {
        bad.add(new BadRow(1L, "The first line has to be " + String.join(",", header) + "."));
        return;
      }
      List<R> slice = new ArrayList<>(SLICE);
      for (List<String> row = file.row(); row != null; row = file.row()) {
        R read = checked(row);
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

  private R checked(List<String> row) {
    rows++;
    try {
      if (row.size() != header.size()) {
        throw new Wrong("This line needs " + header.size() + " columns.");
      }
      return reader.read(file.line(), row);
    } catch (Wrong wrong) {
      bad.add(new BadRow(file.line(), wrong.getMessage()));
      return null;
    }
  }
}
