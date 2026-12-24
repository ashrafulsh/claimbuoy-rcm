package io.claimbuoy.x12;

import static io.claimbuoy.x12.ContentException.Code.AMOUNT;
import static io.claimbuoy.x12.ContentException.Code.CHARACTER;
import static io.claimbuoy.x12.ContentException.Code.DELIMITER;
import static io.claimbuoy.x12.ContentException.Code.EMPTY;
import static io.claimbuoy.x12.ContentException.Code.NUMBER;
import static io.claimbuoy.x12.ContentException.Code.TOO_LONG;
import static io.claimbuoy.x12.ContentException.Code.TOO_MANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.x12.Claim.Line;
import io.claimbuoy.x12.Claim.Person;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ClaimFileWriterTest {
  private final ClaimFileWriter writer = new ClaimFileWriter();

  @Test
  void writesOnePatientAndOneSubscriberClaim() {
    String written = Samples.write(Samples.file(Samples.childClaim(), Samples.ownClaim()));

    assertThat(written.split("~"))
        .containsExactly(Samples.resource("/claims/two-claims.txt").strip().split("~\\n?"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"Smith*Jones", "Smith~Jones", "Smith:Jones", "Smith^Jones"})
  void refusesDelimiterInName(String name) {
    assertThat(writer.check(patientNamed(name)))
        .hasValueSatisfying(
            problem -> {
              assertThat(problem.field()).isEqualTo("patient.lastName");
              assertThat(problem.code()).isEqualTo(DELIMITER);
              assertThat(problem).hasMessageNotContaining("Smith");
            });
  }

  @ParameterizedTest
  @CsvSource({"Müller,MULLER", "d'Été,D'ETE", "  Ñandú , NANDU", "O(Neil),O(NEIL)"})
  void foldsAccentsAndRaisesLetters(String name, String expected) {
    assertThat(Samples.write(Samples.file(patientNamed(name))))
        .contains("NM1*QC*1*" + expected + "*CHILD~");
  }

  @ParameterizedTest
  @ValueSource(strings = {"Иванов", "Smith\u0000", "Sm\nith", "Ünal\u200b", "١٢"})
  void refusesWhatTheBasicSetCannotHold(String name) {
    assertThat(writer.check(patientNamed(name)).orElseThrow().code()).isEqualTo(CHARACTER);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "\u0301"})
  void neverSendsABlankName(String name) {
    assertThat(writer.check(patientNamed(name)).orElseThrow().code()).isEqualTo(EMPTY);
  }

  @Test
  void refusesATooLongNameInsteadOfCuttingIt() {
    assertThat(writer.check(patientNamed("A".repeat(60)))).isEmpty();
    assertThat(writer.check(patientNamed("A".repeat(61))).orElseThrow().code()).isEqualTo(TOO_LONG);
  }

  @Test
  void refusesATotalThatIsNotTheSumOfTheLines() {
    Claim claim = Samples.ownClaim();

    assertThat(writer.check(Samples.withLines(claim, 8001, claim.lines())).orElseThrow())
        .satisfies(problem -> assertThat(problem.field()).isEqualTo("totalCents"))
        .satisfies(problem -> assertThat(problem.code()).isEqualTo(AMOUNT));
  }

  @Test
  void refusesNegativeChargesNoLinesAndFiftyOneLines() {
    Claim claim = Samples.ownClaim();
    Line line = claim.lines().getFirst();
    Line negative = new Line("L9", line.serviceDate(), "ZZ1", List.of(), -100, 1, List.of(1));
    Line pointsNowhere = new Line("L9", line.serviceDate(), "ZZ1", List.of(), 100, 1, List.of(2));

    assertThat(writer.check(Samples.withLines(claim, -100, List.of(negative))).orElseThrow().code())
        .isEqualTo(AMOUNT);
    assertThat(writer.check(Samples.withLines(claim, 0, List.of())).orElseThrow().code())
        .isEqualTo(EMPTY);
    assertThat(
            writer
                .check(Samples.withLines(claim, 51 * 5050, Collections.nCopies(51, line)))
                .orElseThrow()
                .code())
        .isEqualTo(TOO_MANY);
    assertThat(
            writer
                .check(Samples.withLines(claim, 100, List.of(pointsNowhere)))
                .orElseThrow()
                .field())
        .isEqualTo("lines[0].diagnosisPointers");
  }

  @Test
  void writesNothingWhenOneClaimIsRefused() {
    var out = new java.io.ByteArrayOutputStream();

    assertThatThrownBy(
            () -> writer.write(out, Samples.file(Samples.ownClaim(), patientNamed("A*B"))))
        .isInstanceOf(ContentException.class);
    assertThat(out.size()).isZero();
  }

  @ParameterizedTest
  @CsvSource({
    "0,7,1,ZZ DESK,envelope.controlNumber",
    "-1,7,1,ZZ DESK,envelope.controlNumber",
    "1000000000,7,1,ZZ DESK,envelope.controlNumber",
    "41,0,1,ZZ DESK,groupControl",
    "41,1000000000,1,ZZ DESK,groupControl",
    "41,7,0,ZZ DESK,setControl",
    "41,7,1000000000,ZZ DESK,setControl",
    "41,7,1,ZZ*DESK,header.contactName"
  })
  void writesNothingWhenTheHeaderIsRefused(
      int interchange, int group, int set, String contact, String field) {
    var out = new java.io.ByteArrayOutputStream();
    Envelope envelope =
        new Envelope("ZZBILLER", "ZZCLEAR", Samples.ENVELOPE.createdAt(), interchange, false);
    ClaimFile.Header header =
        new ClaimFile.Header("ZZBATCH1", "ZZ BILLING CO", contact, "5550100", "ZZ CLEARING");
    ClaimFile file = new ClaimFile(envelope, group, set, header, List.of(Samples.ownClaim()));

    assertThatThrownBy(() -> writer.write(out, file))
        .isInstanceOfSatisfying(
            ContentException.class, problem -> assertThat(problem.field()).isEqualTo(field));
    assertThat(out.size()).isZero();
  }

  @Test
  void refusesWhatItsOwnReaderWouldRefuse() {
    Claim claim = Samples.ownClaim();
    long most = 1_000_000_000_000L;

    assertThat(refused(claim, most, line(most, 1)))
        .isEqualTo(new Refusal("lines[0].chargeCents", AMOUNT));
    assertThat(refused(claim, most, line(most - 1, 1), line(1, 1)))
        .isEqualTo(new Refusal("totalCents", AMOUNT));
    assertThat(refused(claim, 0, line(Long.MAX_VALUE, 1), line(Long.MAX_VALUE, 1)))
        .isEqualTo(new Refusal("lines[0].chargeCents", AMOUNT));
    assertThat(refused(claim, 1, line(1, 1_000_000_000)))
        .isEqualTo(new Refusal("lines[0].units", NUMBER));

    Claim largest = Samples.withLines(claim, most - 1, List.of(line(most - 1, 999_999_999)));
    assertThat(
            Samples.only(
                Samples.read(Samples.write(Samples.file(largest))), X12Event.SubmittedClaim.class))
        .containsExactly(new X12Event.SubmittedClaim(1, largest));
  }

  private record Refusal(String field, ContentException.Code code) {}

  private Refusal refused(Claim claim, long total, Line... lines) {
    ContentException problem =
        writer.check(Samples.withLines(claim, total, List.of(lines))).orElseThrow();
    return new Refusal(problem.field(), problem.code());
  }

  private static Line line(long cents, int units) {
    return new Line("L1", LocalDate.of(2026, 12, 1), "ZZ101", List.of(), cents, units, List.of(1));
  }

  @Test
  void theEnvelopeHasItsFixedWidthAndTheTestFlag() {
    String written = Samples.write(Samples.file(Samples.ownClaim()));

    assertThat(written.indexOf('~')).isEqualTo(105);
    assertThat(written.substring(99, 106)).isEqualTo("*0*T*:~");
    assertThat(written).contains("*000000041*0*T*:~");
  }

  private static Claim patientNamed(String lastName) {
    return Samples.withPatient(
        Samples.childClaim(),
        new Person(lastName, "CHILD", "", LocalDate.of(2020, 1, 1), "U", Samples.ADDRESS));
  }
}
