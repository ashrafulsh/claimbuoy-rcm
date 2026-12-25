package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.X12Event.Benefit;
import io.claimbuoy.x12.X12Event.EligibilityAnswer;
import io.claimbuoy.x12.X12Event.EligibilityAsked;
import io.claimbuoy.x12.X12Event.Period;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EligibilityTest {
  private static final String TRACE = "ZZT00000000000000001";
  private static final Person WOBBLE =
      new Person("TESTERSON", "WOBBLE", "", LocalDate.of(1980, 2, 29), "U", null);
  private static final String[] UP_TO_THE_MEMBER = {
    "BHT*0022*11*" + TRACE + "*20261225*0930",
    "HL*1**20*1",
    "NM1*PR*2*ZORBLATT*****PI*ZZPAY01",
    "HL*2*1*21*1",
    "NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015",
    "HL*3*2*22*0",
    "TRN*2*" + TRACE + "*9000000015",
    "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001"
  };

  @Test
  void writesTheQuestionOfAPatientWhoIsTheHolder() throws IOException {
    String text = write(question(WOBBLE, null));

    assertThat(text)
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*ZZBILLER       *ZZ*ZZCLEAR        \
            *261224*0930*^*00501*000000041*0*T*:~
            GS*HS*ZZBILLER*ZZCLEAR*20261224*0930*41*X*005010X279A1~
            ST*270*0001*005010X279A1~
            BHT*0022*13*ZZT00000000000000001*20261224*0930~
            HL*1**20*1~
            NM1*PR*2*ZORBLATT*****PI*ZZPAY01~
            HL*2*1*21*1~
            NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015~
            HL*3*2*22*0~
            TRN*1*ZZT00000000000000001*9000000015~
            NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
            DMG*D8*19800229*U~
            DTP*291*D8*20261225~
            EQ*ZA~
            SE*13*0001~
            GE*1*41~
            IEA*1*000000041~
            """
                .replace("\n", ""));
  }

  @Test
  void readsBackWhatItWrites() throws IOException {
    Person parent = new Person("TESTERSON", "PARENT", "", null, "", null);
    for (EligibilityQuestion question :
        List.of(question(WOBBLE, null), question(parent, WOBBLE), question(parent, null))) {
      List<X12Event> events = Samples.read(write(question));

      assertThat(Samples.issueTypes(events)).isEmpty();
      assertThat(Samples.only(events, EligibilityAsked.class))
          .containsExactly(new EligibilityAsked(question));
    }
  }

  @Test
  void refusesAMarkInANameAndWritesNothing() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Person wrong = new Person("TEST*ERSON", "WOBBLE", "", null, "", null);

    assertThatThrownBy(
            () -> new EligibilityFileWriter().write(out, Samples.ENVELOPE, question(wrong, null)))
        .isInstanceOf(ContentException.class)
        .hasMessageContaining("subscriber.lastName");
    assertThat(out.size()).isZero();
  }

  @Test
  void readsAmountsSharesDaysAndWhatItDoesNotKnow() {
    List<X12Event> events =
        answer(
            "DTP*291*RD8*20260101-20261231",
            "EB*1**ZA^ZB",
            "EB*C**ZA***23*500",
            "EB*C**ZA***29*100",
            "EB*B**ZA****20",
            "EB*A**ZA*****.2",
            "EB*QQ*IND*ZA**ZZPLAN*******N",
            "DTP*292*D8*20260301",
            "MSG*ZZ CALL THE PLAN");

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, EligibilityAnswer.class))
        .containsExactly(
            new EligibilityAnswer(
                "22",
                List.of(TRACE),
                "ZZM0000001",
                List.of(new Period("291", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))),
                List.of(),
                List.of(
                    benefit("1", List.of("ZA", "ZB"), "", null, null),
                    benefit("C", List.of("ZA"), "23", 50000L, null),
                    benefit("C", List.of("ZA"), "29", 10000L, null),
                    benefit("B", List.of("ZA"), "", 2000L, null),
                    benefit("A", List.of("ZA"), "", null, new BigDecimal(".2")),
                    new Benefit(
                        "QQ",
                        "IND",
                        List.of("ZA"),
                        "",
                        null,
                        null,
                        "N",
                        "",
                        List.of(
                            new Period("292", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 1))),
                        List.of("ZZ CALL THE PLAN")))));
  }

  @Test
  void aRefusalOfThePayerHasItsReason() {
    List<X12Event> events =
        Samples.read(
            Interchange.eligibilityAnswer()
                .with(
                    "BHT*0022*11*" + TRACE + "*20261225*0930",
                    "HL*1**20*0",
                    "AAA*Y**42*R",
                    "NM1*PR*2*ZORBLATT*****PI*ZZPAY01")
                .text());

    EligibilityAnswer answer = Samples.only(events, EligibilityAnswer.class).getFirst();
    assertThat(answer.level()).isEqualTo("20");
    assertThat(answer.traces()).isEmpty();
    assertThat(answer.refusals()).containsExactly("42");
  }

  @Test
  void twoMembersAreTwoAnswers() {
    List<X12Event> events =
        answer(
            "EB*1**ZA",
            "HL*4*2*22*0",
            "TRN*2*ZZOTHER*9000000015",
            "NM1*IL*1*TESTERSON*OTHER****MI*ZZM0000002",
            "EB*6**ZA");

    assertThat(Samples.only(events, EligibilityAnswer.class))
        .extracting(answer -> answer.memberId() + " " + answer.benefits().getFirst().kind())
        .containsExactly("ZZM0000001 1", "ZZM0000002 6");
  }

  @Test
  void aSegmentOfOthersIsKeptAndTheRelatedPartyIsNotTheMember() {
    List<X12Event> events =
        answer("EB*1**ZA", "LS*2120", "NM1*IL*1*ZZOTHER*****MI*ZZWRONG", "LE*2120");

    assertThat(Samples.issueTypes(events)).containsOnly(Issue.Type.UNMODELLED_SEGMENT);
    assertThat(Samples.only(events, EligibilityAnswer.class).getFirst().memberId())
        .isEqualTo("ZZM0000001");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "EB*A**ZA*****20",
        "EB*A**ZA*****-.2",
        "EB*C**ZA***23*1E5",
        "EB*1**ZA~DTP*292*RD8*20261231",
        "EB*1**ZA~DTP*292*D8*20260231",
        "EB*1**ZA~HL*4*1*22*0",
        "EB*1**ZA~HL*4*3*22*0"
      })
  void aWrongValueOrParentRefusesTheAnswer(String segments) {
    List<X12Event> events = answer(segments.split("~"));

    assertThat(Samples.only(events, TransactionEnd.class).getFirst().accepted()).isFalse();
  }

  @Test
  void hidesThePersonFromALog() {
    assertThat(question(WOBBLE, null).toString()).doesNotContain("TESTERSON", "ZZM0000001");
  }

  private static Benefit benefit(
      String kind, List<String> types, String period, Long cents, BigDecimal share) {
    return new Benefit(kind, "", types, period, cents, share, "", "", List.of(), List.of());
  }

  private static List<X12Event> answer(String... rest) {
    String[] all = new String[UP_TO_THE_MEMBER.length + rest.length];
    System.arraycopy(UP_TO_THE_MEMBER, 0, all, 0, UP_TO_THE_MEMBER.length);
    System.arraycopy(rest, 0, all, UP_TO_THE_MEMBER.length, rest.length);
    return Samples.read(Interchange.eligibilityAnswer().with(all).text());
  }

  private static EligibilityQuestion question(Person subscriber, Person patient) {
    return new EligibilityQuestion(
        "ZORBLATT",
        "ZZPAY01",
        "ZZ DEMO GROUP",
        "9000000015",
        TRACE,
        "ZZM0000001",
        subscriber,
        patient,
        "ZA",
        LocalDate.of(2026, 12, 25));
  }

  private static String write(EligibilityQuestion question) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new EligibilityFileWriter().write(out, Samples.ENVELOPE, question);
    return out.toString(StandardCharsets.US_ASCII);
  }
}
