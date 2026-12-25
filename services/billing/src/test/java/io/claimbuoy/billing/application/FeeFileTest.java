package io.claimbuoy.billing.application;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.FeeRow;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FeeFileTest {

  private static final String HEADER = "code,modifier,place_of_service,amount\n";

  private final List<FeeRow> rows = new ArrayList<>();

  @Test
  void amountsBecomeCents() {
    RowFile<FeeRow> file =
        read(
            "ZZ101,,,100.00\nZZ101,Z1,,90.5\nZZ101,Z1,11,0\nZZ102,,11,33.33\nZZ103,,,99999999.99\n");

    assertThat(file.bad()).isEmpty();
    assertThat(rows)
        .containsExactly(
            new FeeRow(2, "ZZ101", "", "", 100_00),
            new FeeRow(3, "ZZ101", "Z1", "", 90_50),
            new FeeRow(4, "ZZ101", "Z1", "11", 0),
            new FeeRow(5, "ZZ102", "", "11", 33_33),
            new FeeRow(6, "ZZ103", "", "", 9_999_999_999L));
  }

  @Test
  void aWrongAmountRefusesTheFileAndNamesItsRow() {
    RowFile<FeeRow> file =
        read(
            "ZZ101,,,-1.00\nZZ102,,,1.005\nZZ103,,,\nZZ104,,,1e3\nZZ105,,,100000000.00\n"
                + "ZZ106,,,\"1,000.00\"\nzz107,,,1\nZZ108,z1,,1\nZZ109,,111,1\nZZ110,,,1.00\n");

    assertThat(file.bad())
        .extracting(BadRow::line)
        .containsExactly(2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
    assertThat(rows).isEmpty();
  }

  private RowFile<FeeRow> read(String content) {
    RowFile<FeeRow> file = FeeFile.of(new ByteArrayInputStream((HEADER + content).getBytes(UTF_8)));
    file.read(rows::addAll);
    return file;
  }
}
