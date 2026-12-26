package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.X12Event.AckClaim;
import io.claimbuoy.x12.X12Event.ClaimStatus;
import io.claimbuoy.x12.X12Event.StatusAnswer;
import io.claimbuoy.x12.X12Event.StatusAsked;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StatusTest {
  private static final String TRACE = "ZZT00000000000000001";
  private static final LocalDate DAY = LocalDate.of(2026, 12, 24);
  private static final Person WOBBLE =
      new Person("TESTERSON", "WOBBLE", "", LocalDate.of(1980, 2, 29), "U", null);

  @Test
  void writesTheQuestionAboutAClaim() throws IOException {
    assertThat(write(question("ZZICN1", WOBBLE, null, DAY)))
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*ZZBILLER       *ZZ*ZZCLEAR        \
            *261224*0930*^*00501*000000041*0*T*:~
            GS*HR*ZZBILLER*ZZCLEAR*20261224*0930*41*X*005010X212~
            ST*276*0001*005010X212~
            BHT*0010*13*ZZT00000000000000001*20261224*0930~
            HL*1**20*1~
            NM1*PR*2*ZORBLATT*****PI*ZZPAY01~
            HL*2*1*21*1~
            NM1*41*2*ZZ DEMO GROUP*****46*ZZBILLER~
            HL*3*2*19*1~
            NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015~
            HL*4*3*22*0~
            DMG*D8*19800229*U~
            NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
            TRN*1*ZZT00000000000000001~
            REF*1K*ZZICN1~
            REF*EJ*PCN1~
            AMT*T3*150.50~
            DTP*472*D8*20261224~
            SE*17*0001~
            GE*1*41~
            IEA*1*000000041~
            """
                .replace("\n", ""));
  }

  @Test
  void readsBackWhatItWrites() throws IOException {
    Person parent = new Person("TESTERSON", "PARENT", "", null, "", null);
    for (StatusQuestion question :
        List.of(
            question("ZZICN1", WOBBLE, null, DAY),
            question("", parent, WOBBLE, DAY.plusDays(3)),
            question("", parent, null, DAY))) {
      List<X12Event> events = Samples.read(write(question));

      assertThat(Samples.issueTypes(events)).isEmpty();
      assertThat(Samples.only(events, StatusAsked.class))
          .containsExactly(new StatusAsked(question));
    }
  }

  @Test
  void refusesAMarkInAPayerNumberAndWritesNothing() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    assertThatThrownBy(
            () ->
                new StatusFileWriter()
                    .write(out, Samples.ENVELOPE, question("ZZ~1", WOBBLE, null, DAY)))
        .isInstanceOf(ContentException.class)
        .hasMessageContaining("payerClaimNumber");
    assertThat(out.size()).isZero();
  }

  @Test
  void readsWhatThePayerPaidAndWhatEachStatusSays() {
    List<X12Event> events =
        answer(
            "HL*4*3*22*0",
            "STC*ZZF1:ZZ20*20261224**150.50*120.25*20261220**20261221*ZZCHECK1*ZZF1:ZZ21:IL",
            "REF*1K*ZZICN1",
            "REF*EJ*PCN1",
            "DTP*472*D8*20261201",
            "SVC*HC:ZZ101*150.50*120.25****2",
            "STC*ZZF1:ZZ22*20261224",
            "REF*FJ*L1");

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, AckClaim.class)).isEmpty();
    assertThat(Samples.only(events, StatusAnswer.class))
        .containsExactly(
            new StatusAnswer(
                new AckClaim(
                    "ZZPAY01",
                    "22",
                    TRACE,
                    DAY,
                    "ZZICN1",
                    15050,
                    List.of(
                        new ClaimStatus("ZZF1", "ZZ20", "", ""),
                        new ClaimStatus("ZZF1", "ZZ21", "IL", ""),
                        new ClaimStatus("ZZF1", "ZZ22", "", "L1"))),
                "PCN1",
                12025));
  }

  @Test
  void anAnswerWithoutAnAmountPaidNothing() {
    List<X12Event> events = answer("HL*4*3*22*0", "STC*ZZP1:ZZ20*20261224");

    assertThat(Samples.only(events, StatusAnswer.class))
        .extracting(StatusAnswer::paidCents)
        .containsExactly(0L);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HL*4*2*22*0", "HL*4*1*22*0", "HL*4**22*0", "HL*4*3*23*0"})
  void refusesALevelWithAWrongParent(String level) {
    List<X12Event> events = answer(level, "STC*ZZP1:ZZ20*20261224");

    assertThat(Samples.issueTypes(events)).contains(Issue.Type.LEVEL_PARENT_INVALID);
    assertThat(Samples.only(events, X12Event.TransactionEnd.class))
        .extracting(X12Event.TransactionEnd::accepted)
        .containsExactly(false);
  }

  private static List<X12Event> answer(String level, String... told) {
    String[] before = {
      "BHT*0010*08*ZZB1*20261224*0930*DG",
      "HL*1**20*1",
      "NM1*PR*2*ZORBLATT*****PI*ZZPAY01",
      "HL*2*1*21*1",
      "NM1*41*2*ZZ DEMO GROUP*****46*ZZBILLER",
      "HL*3*2*19*1",
      "NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015",
      level,
      "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001",
      "TRN*2*" + TRACE
    };
    String[] all = java.util.Arrays.copyOf(before, before.length + told.length);
    System.arraycopy(told, 0, all, before.length, told.length);
    return Samples.read(Interchange.statusAnswer().with(all).text());
  }

  private static StatusQuestion question(
      String payerNumber, Person subscriber, Person patient, LocalDate last) {
    return new StatusQuestion(
        "ZORBLATT",
        "ZZPAY01",
        "ZZ DEMO GROUP",
        "9000000015",
        TRACE,
        "PCN1",
        payerNumber,
        "ZZM0000001",
        subscriber,
        patient,
        15050,
        DAY,
        last);
  }

  private static String write(StatusQuestion question) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new StatusFileWriter().write(out, Samples.ENVELOPE, question);
    return out.toString(StandardCharsets.US_ASCII);
  }
}
