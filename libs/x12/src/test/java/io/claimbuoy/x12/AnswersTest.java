package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.claimbuoy.x12.X12Event.AckClaim;
import io.claimbuoy.x12.X12Event.AckGroup;
import io.claimbuoy.x12.X12Event.AckIssue;
import io.claimbuoy.x12.X12Event.AckTransaction;
import io.claimbuoy.x12.X12Event.ClaimStatus;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AnswersTest {
  @Test
  void anAnswerWithManyFaultsKeepsTheFirstHundred() {
    String[] segments =
        IntStream.range(0, 2_000)
            .mapToObj(
                at ->
                    switch (at) {
                      case 0 -> "AK1*HC*7";
                      case 1 -> "AK2*837*0001";
                      case 1_998 -> "IK5*R*5";
                      case 1_999 -> "AK9*R*1*1*0";
                      default -> "IK3*CLM*%d**8".formatted(at);
                    })
            .toArray(String[]::new);

    List<X12Event> events = Samples.read(Interchange.syntaxAnswer().with(segments).text());

    assertThat(Samples.only(events, AckTransaction.class).getFirst().issues()).hasSize(100);
  }

  @Test
  void readsAnAcceptedAndARefusedTransaction() {
    List<X12Event> events =
        Samples.read(
            Interchange.syntaxAnswer()
                .with(
                    "AK1*HC*7*005010X222A1",
                    "AK2*837*000000001*005010X222A1",
                    "IK5*A",
                    "AK2*837*000000002*005010X222A1",
                    "IK3*CLM*22**8",
                    "CTX*CLM01:PCN1",
                    "IK4*2*782*1",
                    "IK4*5:3*1325*7*9",
                    "IK3*NM1*8*2010*3",
                    "IK5*R*5***I6",
                    "AK9*P*2*2*1*3")
                .text());

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, AckTransaction.class))
        .containsExactly(
            new AckTransaction(7, "837", "000000001", "A", List.of(), List.of()),
            new AckTransaction(
                7,
                "837",
                "000000002",
                "R",
                List.of("5", "I6"),
                List.of(
                    new AckIssue("CLM", 22, "", "1", 2, 0),
                    new AckIssue("CLM", 22, "", "7", 5, 3),
                    new AckIssue("NM1", 8, "2010", "3", 0, 0))));
    assertThat(Samples.only(events, AckGroup.class))
        .containsExactly(new AckGroup(7, "P", 2, 2, 1, List.of("3")));
  }

  @Test
  void readsAnAnswerWithTheVersionThatMedicarePrints() {
    String text =
        Interchange.syntaxAnswer()
            .with("AK1*HC*7", "AK2*837*0001", "IK5*A", "AK9*A*1*1*1")
            .text()
            .replace("005010X231A1", "005010X231");

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, AckTransaction.class)).hasSize(1);
  }

  @Test
  void readsTheAnswerToEachClaim() {
    List<X12Event> events = Samples.read(claimAnswer("HL*4*3*PT"));

    assertThat(Samples.issueTypes(events)).isEmpty();
    LocalDate day = LocalDate.of(2026, 12, 24);
    assertThat(Samples.only(events, AckClaim.class))
        .containsExactly(
            new AckClaim("ZZPAY01", "20", "ZZR1", null, "", 0, List.of()),
            new AckClaim(
                "ZZPAY01",
                "21",
                "ZZBATCH1",
                day,
                "",
                23000,
                List.of(new ClaimStatus("ZZA1", "ZZ19", "PR", ""))),
            new AckClaim(
                "ZZPAY01",
                "PT",
                "PCN1",
                day,
                "ZZICN1",
                15000,
                List.of(new ClaimStatus("ZZA2", "ZZ20", "", ""))),
            new AckClaim(
                "ZZPAY01",
                "PT",
                "PCN2",
                day,
                "",
                8000,
                List.of(
                    new ClaimStatus("ZZA3", "ZZ21", "", ""),
                    new ClaimStatus("ZZA3", "ZZ22", "IL", ""),
                    new ClaimStatus("ZZA3", "ZZ23", "", "L2"))));
  }

  @Test
  void refusesAPatientLevelWithAWrongParent() {
    List<X12Event> events = Samples.read(claimAnswer("HL*4*2*PT"));

    assertThat(Samples.issueTypes(events)).contains(Issue.Type.LEVEL_PARENT_INVALID);
    assertThat(Samples.only(events, AckClaim.class)).extracting("reference").doesNotContain("PCN1");
  }

  @Test
  void writesAndReadsTheAnswerToAnEnvelope() throws IOException {
    TaOne answer = new TaOne(41, LocalDate.of(2026, 12, 24), LocalTime.of(9, 30), "R", "024");
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    TaOne.write(out, Samples.ENVELOPE, answer);
    List<X12Event> events = Samples.read(out.toByteArray());

    assertThat(Samples.only(events, TaOne.class)).containsExactly(answer);
    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(events.getLast()).isEqualTo(new InterchangeEnd(41, true));
  }

  @Test
  void writesAndReadsTheAnswerToGroups() throws IOException {
    List<SyntaxAnswer> answers =
        List.of(
            new SyntaxAnswer(
                "HP",
                7,
                "005010X221A1",
                List.of(
                    new SyntaxAnswer.Set("835", "0001", true),
                    new SyntaxAnswer.Set("835", "0002", false))),
            new SyntaxAnswer(
                "HP", 8, "005010X221A1", List.of(new SyntaxAnswer.Set("835", "0001", true))),
            new SyntaxAnswer(
                "HP", 9, "005010X221A1", List.of(new SyntaxAnswer.Set("835", "0001", false))));
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    SyntaxAnswer.write(out, Samples.ENVELOPE, 5, 21, answers);
    List<X12Event> events = Samples.read(out.toByteArray());

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, X12Event.TransactionStart.class))
        .extracting(X12Event.TransactionStart::setControl)
        .containsExactly("000000021", "000000022", "000000023");
    assertThat(Samples.only(events, AckTransaction.class))
        .extracting(AckTransaction::groupControl, AckTransaction::setControl, AckTransaction::code)
        .containsExactly(
            tuple(7, "0001", "A"),
            tuple(7, "0002", "R"),
            tuple(8, "0001", "A"),
            tuple(9, "0001", "R"));
    assertThat(Samples.only(events, AckGroup.class))
        .containsExactly(
            new AckGroup(7, "P", 2, 2, 1, List.of()),
            new AckGroup(8, "A", 1, 1, 1, List.of()),
            new AckGroup(9, "R", 1, 1, 0, List.of()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"00*01", "001", "0001~", ""})
  void neverWritesABrokenAnswerToASet(String setControl) {
    SyntaxAnswer answer =
        new SyntaxAnswer(
            "HP", 7, "005010X221A1", List.of(new SyntaxAnswer.Set("835", setControl, true)));

    assertThatThrownBy(
            () ->
                SyntaxAnswer.write(
                    new ByteArrayOutputStream(), Samples.ENVELOPE, 5, 1, List.of(answer)))
        .isInstanceOf(ContentException.class);
  }

  @Test
  void theFirstStateOfAClaimKeepsItsAmount() {
    String text =
        claimAnswer("HL*4*3*PT")
            .replace(
                "STC*ZZA2:ZZ20*20261224*WQ*150~", "STC*ZZA2:ZZ20**WQ*150~STC*ZZA2:ZZ24**WQ*7~");

    AckClaim answer =
        Samples.only(Samples.read(X12ReaderTest.recount(text)), AckClaim.class).stream()
            .filter(claim -> claim.reference().equals("PCN1"))
            .findFirst()
            .orElseThrow();

    assertThat(answer.chargeCents()).isEqualTo(15000);
    assertThat(answer.statusDate()).isNull();
    assertThat(answer.statuses()).hasSize(2);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "null",
      value = {"R*X,024", "R,02~", "null,024", "R,null", "AB,024", "R,0244", "R,24"})
  void neverWritesABrokenAnswerToAnEnvelope(String code, String note) {
    assertRefused(new TaOne(41, LocalDate.of(2026, 12, 24), LocalTime.of(9, 30), code, note));
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 1_000_000_000})
  void neverWritesAnAnswerToAnImpossibleNumber(int number) {
    assertRefused(new TaOne(number, LocalDate.of(2026, 12, 24), LocalTime.of(9, 30), "R", "024"));
  }

  private static void assertRefused(TaOne answer) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    assertThatThrownBy(() -> TaOne.write(out, Samples.ENVELOPE, answer))
        .isInstanceOf(ContentException.class);
    assertThat(out.size()).isZero();
  }

  static String claimAnswer(String firstPatient) {
    return Interchange.claimAnswer()
        .with(
            "BHT*0085*08*ZZB1*20261224*0930*TH",
            "HL*1**20*1",
            "NM1*PR*2*ZZ PAYER ONE*****PI*ZZPAY01",
            "TRN*1*ZZR1",
            "DTP*050*D8*20261224",
            "HL*2*1*21*1",
            "NM1*41*2*ZZ BILLING CO*****46*ZZBILLER",
            "TRN*2*ZZBATCH1",
            "STC*ZZA1:ZZ19:PR*20261224*WQ*230",
            "QTY*90*2",
            "AMT*YU*230",
            "HL*3*2*19*1",
            "NM1*85*2*ZZ DEMO GROUP*****XX*9000000015",
            firstPatient,
            "NM1*QC*1*ZZDEMO*CHILD****MI*ZZM1",
            "TRN*2*PCN1",
            "STC*ZZA2:ZZ20*20261224*WQ*150",
            "REF*1K*ZZICN1",
            "DTP*472*D8*20261201",
            "HL*5*3*PT",
            "NM1*QC*1*ZZDEMO*OTHER****MI*ZZM2",
            "TRN*2*PCN2",
            "STC*ZZA3:ZZ21*20261224*U*80******ZZA3:ZZ22:IL",
            "SVC*HC:ZZ102*50.50*****2",
            "STC*ZZA3:ZZ23*20261224*U",
            "REF*FJ*L2")
        .text();
  }
}
