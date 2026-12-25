package io.claimbuoy.billing.application;

import static io.claimbuoy.billing.application.RowFile.require;

import io.claimbuoy.billing.domain.FeeRow;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

final class FeeFile {

  private static final List<String> HEADER =
      List.of("code", "modifier", "place_of_service", "amount");
  private static final Pattern PAIR = Pattern.compile("([A-Z0-9]{2})?");
  private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,8}(\\.[0-9]{1,2})?");

  private FeeFile() {}

  static RowFile<FeeRow> of(InputStream content) {
    return new RowFile<>(HEADER, FeeFile::read, content);
  }

  private static FeeRow read(long line, List<String> row) {
    return new FeeRow(
        line,
        CodeFile.code(row.get(0), "code"),
        pair(row.get(1), "modifier"),
        pair(row.get(2), "place_of_service"),
        cents(row.get(3)));
  }

  private static String pair(String text, String column) {
    return require(
        PAIR.matcher(text).matches(),
        text,
        column + " needs 2 capital letters or digits, or nothing.");
  }

  private static long cents(String text) {
    String amount =
        require(
            AMOUNT.matcher(text).matches(),
            text,
            "amount is a number such as 120.50, from 0 to 99999999.99.");
    return new BigDecimal(amount).movePointRight(2).longValueExact();
  }
}
