package io.claimbuoy.billing.application;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.CodeRow;
import io.claimbuoy.billing.domain.CodeSet.Kind;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CodeFileTest {

  private static final String HEADER = "code,description,effective_from,effective_to\n";
  private static final LocalDate NEW_YEAR = LocalDate.of(2026, 1, 1);

  private final List<CodeRow> rows = new ArrayList<>();

  @Test
  void aMarkQuotesAndLineEndsAreUnderstood() {
    RowFile<CodeRow> file =
        read(
            "\uFEFF"
                + HEADER.replace("\n", "\r\n")
                + "ZZ101,\"Demo visit, \"\"short\"\"\nsecond line\",2026-01-01,\r\n"
                + "\r\nZZ102,=1+1,2026-01-01,2026-06-30");

    assertThat(file.bad()).isEmpty();
    assertThat(rows)
        .containsExactly(
            new CodeRow.Entry(
                2, "ZZ101", "Demo visit, \"short\"\nsecond line", new Days(NEW_YEAR, null)),
            new CodeRow.Entry(5, "ZZ102", "=1+1", new Days(NEW_YEAR, LocalDate.of(2026, 6, 30))));
  }

  @Test
  void aStatusCategorySaysWhatItMeansForTheClaim() {
    RowFile<CodeRow> good = categories("ZZA3,Demo rejected,2026-01-01,,REJECTED\n");
    RowFile<CodeRow> bad =
        categories(
            "ZZA3,Demo,2026-01-01,,REJECTED\n"
                + "ZZA4,Demo,2026-01-01,,rejected\n"
                + "ZZA5,Demo,2026-01-01,,\n");

    assertThat(good.bad()).isEmpty();
    assertThat(rows)
        .containsExactly(
            new CodeRow.Entry(
                2, "ZZA3", "Demo rejected", new Days(NEW_YEAR, null), CategoryRole.REJECTED));
    assertThat(bad.bad()).extracting(BadRow::line).containsExactly(3L, 4L);
  }

  private RowFile<CodeRow> categories(String content) {
    RowFile<CodeRow> file =
        CodeFile.of(Kind.CLAIM_STATUS_CATEGORY, text(HEADER.replace("\n", ",role\n") + content));
    file.read(rows::addAll);
    return file;
  }

  @Test
  void everyBadRowIsNamedWithItsLine() {
    RowFile<CodeRow> file =
        read(
            HEADER
                + "ZZ101,Demo,2026-01-01,\n"
                + "zz102,Demo,2026-01-01,\n"
                + "ZZ103,,2026-01-01,\n"
                + "ZZ104,Demo,2026-02-30,\n"
                + "ZZ105,Demo,2026-01-02,2026-01-01\n"
                + "ZZ106,Demo\n"
                + "ZZ107,De\u0000mo,2026-01-01,\n");

    assertThat(file.bad()).extracting(BadRow::line).containsExactly(3L, 4L, 5L, 6L, 7L, 8L);
    assertThat(rows).isEmpty();
  }

  @Test
  void theListOfBadRowsEndsAtOneHundred() {
    RowFile<CodeRow> file = read(HEADER + "bad,row\n".repeat(500));

    assertThat(file.bad()).hasSize(100);
  }

  @Test
  void otherContentIsRefusedWithOneReason() {
    assertThat(read("").bad()).hasSize(1);
    assertThat(read(HEADER).bad())
        .extracting(BadRow::detail)
        .containsExactly("The file has no rows.");
    assertThat(read("code;description\n").bad().getFirst().detail()).startsWith("The first line");
    assertThat(
            read(new ByteArrayInputStream(
                    (HEADER + "ZZ101,Größe,2026-01-01,").getBytes(ISO_8859_1)))
                .bad())
        .extracting(BadRow::detail)
        .containsExactly("The file is not a text file in UTF-8.");
    assertThat(read(new ByteArrayInputStream(new byte[] {'P', 'K', 3, 4, (byte) 0xFF, 0})).bad())
        .hasSize(1);
    assertThat(read(HEADER + "ZZ101,\"never closed").bad())
        .containsExactly(new BadRow(2L, "A quotation mark is never closed."));
    assertThat(read(HEADER + "ZZ101,\"a\"b,2026-01-01,").bad()).hasSize(1);
    assertThat(read(HEADER + "ZZ101" + ",".repeat(1_000)).bad()).hasSize(1);
  }

  @Test
  void aFieldWithoutAnEndIsNotKeptInMemory() {
    InputStream endless =
        new InputStream() {
          @Override
          public int read() {
            return 'A';
          }
        };

    RowFile<CodeRow> file =
        read(new SequenceInputStream(new ByteArrayInputStream(HEADER.getBytes(UTF_8)), endless));

    assertThat(file.bad()).containsExactly(new BadRow(2L, "A field of this line is too long."));
  }

  @Test
  void rowsComeInSlices() {
    List<Integer> slices = new ArrayList<>();
    StringBuilder text = new StringBuilder(HEADER);
    IntStream.rangeClosed(1, 45_000)
        .forEach(number -> text.append("ZZ").append(number).append(",Demo,2026-01-01,\n"));
    RowFile<CodeRow> file =
        CodeFile.of(Kind.PROCEDURE, new ByteArrayInputStream(text.toString().getBytes(UTF_8)));

    file.read(slice -> slices.add(slice.size()));

    assertThat(slices).containsExactly(20_000, 20_000, 5_000);
    assertThat(file.rows()).isEqualTo(45_000);
  }

  @Test
  void pairsAndUnitsHaveTheirOwnColumns() {
    RowFile<CodeRow> pairs =
        CodeFile.of(
            Kind.PAIR_EDIT,
            text(
                "column_one,column_two,modifier_allowed,effective_from,effective_to\n"
                    + "ZZ101,ZZ201,1,2026-01-01,\nZZ101,ZZ301,2,2026-01-01,\n"));
    RowFile<CodeRow> units =
        CodeFile.of(Kind.UNIT_EDIT, text("code,max_units,basis\nZZ101,2,DAY\nZZ102,2,WEEK\n"));

    pairs.read(rows::addAll);
    units.read(rows::addAll);

    assertThat(pairs.bad()).containsExactly(new BadRow(3L, "modifier_allowed is 0 or 1."));
    assertThat(units.bad()).containsExactly(new BadRow(3L, "basis is LINE or DAY."));
  }

  private RowFile<CodeRow> read(String content) {
    return read(text(content));
  }

  private RowFile<CodeRow> read(InputStream content) {
    RowFile<CodeRow> file = CodeFile.of(Kind.PROCEDURE, content);
    file.read(rows::addAll);
    return file;
  }

  private static InputStream text(String content) {
    return new ByteArrayInputStream(content.getBytes(UTF_8));
  }
}
