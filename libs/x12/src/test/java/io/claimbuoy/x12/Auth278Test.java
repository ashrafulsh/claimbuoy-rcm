package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import io.claimbuoy.x12.X12Event.AuthorizationAsked;
import io.claimbuoy.x12.X12Event.Decision;
import io.claimbuoy.x12.X12Event.ServiceAnswer;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class Auth278Test {
  private static final String TRACE = "ZZT00000000000000002";
  private static final Person WOBBLE =
      new Person("TESTERSON", "WOBBLE", "", LocalDate.of(1980, 2, 29), "U", null);
  private static final LocalDate FIRST = LocalDate.of(2027, 1, 4);
  private static final LocalDate LAST = LocalDate.of(2027, 3, 31);
  private static final String[] UP_TO_THE_EVENT = {
    "BHT*0007*11*" + TRACE + "*20261225*0930*18",
    "HL*1**20*1",
    "NM1*X3*2*QUIBBLE*****PI*ZZPAY03",
    "HL*2*1*21*1",
    "NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015",
    "HL*3*2*22*1",
    "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001",
    "HL*4*3*EV*1",
    "TRN*1*ZZPAYEROWN*9ZZPAYER00",
    "TRN*2*" + TRACE + "*9000000015"
  };

  @Test
  void writesOneLevelForTheEventAndOneForEachService() throws IOException {
    assertThat(write(request(WOBBLE, null, false)))
        .isEqualTo(
            """
            ISA*00*          *00*          *ZZ*ZZBILLER       *ZZ*ZZCLEAR        \
            *261224*0930*^*00501*000000041*0*T*:~
            GS*HI*ZZBILLER*ZZCLEAR*20261224*0930*41*X*005010X217~
            ST*278*0001*005010X217~
            BHT*0007*13*ZZT00000000000000002*20261224*0930~
            HL*1**20*1~
            NM1*X3*2*QUIBBLE*****PI*ZZPAY03~
            HL*2*1*21*1~
            NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015~
            HL*3*2*22*1~
            NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
            DMG*D8*19800229*U~
            HL*4*3*EV*1~
            TRN*1*ZZT00000000000000002*9000000015~
            UM*HS*I**11:B~
            DTP*AAH*RD8*20270104-20270331~
            NM1*SJ*1*ZZDOCTOR*DEMO****XX*9000000056~
            HL*5*4*SS*0~
            DTP*472*RD8*20270104-20270331~
            SV1*HC:ZZ301**UN*2~
            HL*6*4*SS*0~
            DTP*472*D8*20270104~
            SV1*HC:ZZ302**UN*1~
            SE*21*0001~
            GE*1*41~
            IEA*1*000000041~
            """
                .replace("\n", ""));
  }

  @Test
  void readsBackWhatItWrites() throws IOException {
    Person parent = new Person("TESTERSON", "PARENT", "", null, "", null);
    for (AuthorizationRequest request :
        List.of(
            request(WOBBLE, null, false),
            request(parent, WOBBLE, true),
            request(parent, null, true))) {
      List<X12Event> events = Samples.read(write(request));

      assertThat(Samples.issueTypes(events)).isEmpty();
      assertThat(Samples.only(events, AuthorizationAsked.class))
          .containsExactly(new AuthorizationAsked(request));
    }
  }

  @ParameterizedTest
  @CsvSource({"A1,ZZAUTH77,", "A2,ZZAUTH77,", "A3,,0F", "A4,,0U", "A6,ZZAUTH77,"})
  void readsTheFiveAnswers(String action, String number, String reason) {
    String said = "HCR*%s*%s*%s".formatted(action, text(number), text(reason));

    AuthorizationAnswer answer = only(answer("UM*HS*I**11:B", said, "MSG*ZZ CALL THE PLAN"));

    assertThat(answer)
        .isEqualTo(
            new AuthorizationAnswer(
                List.of(TRACE),
                new Decision(action, text(number), text(reason)),
                List.of(),
                List.of("ZZ CALL THE PLAN"),
                List.of(),
                null,
                null));
  }

  @Test
  void eachServiceHasItsOwnUnitsDaysAndNumber() {
    AuthorizationAnswer answer =
        only(
            answer(
                "HCR*A2*ZZAUTH77",
                "HL*5*4*SS*0",
                "HCR*A6*ZZAUTH77",
                "DTP*472*RD8*20270104-20270131",
                "SV1*HC:ZZ301**UN*1",
                "HL*6*4*SS*0",
                "HCR*A3**0F",
                "SV1*HC:ZZ302**UN*1",
                "MSG*ZZ NOT COVERED"));

    assertThat(answer.services())
        .containsExactly(
            new ServiceAnswer(
                "ZZ301", 1, FIRST, LocalDate.of(2027, 1, 31), new Decision("A6", "ZZAUTH77", "")),
            new ServiceAnswer("ZZ302", 1, null, null, new Decision("A3", "", "0F")));
    assertThat(answer.messages()).containsExactly("ZZ NOT COVERED");
  }

  @Test
  void twoEventsAreTwoAnswers() {
    List<AuthorizationAnswer> answers =
        Samples.only(
            answer("HCR*A1*ZZAUTH77", "HL*5*3*EV*0", "TRN*2*ZZOTHER*9000000015", "HCR*A3**0F"),
            AuthorizationAnswer.class);

    assertThat(answers)
        .extracting(one -> one.traces().getFirst() + " " + one.decision().action())
        .containsExactly(TRACE + " A1", "ZZOTHER A3");
  }

  @Test
  void aRefusalAboveTheEventHasItsReasonAndNoDecision() {
    AuthorizationAnswer answer =
        only(
            Samples.read(
                Interchange.authorizationAnswer()
                    .with(
                        "BHT*0007*11*" + TRACE + "*20261225*0930*18",
                        "HL*1**20*0",
                        "NM1*X3*2*QUIBBLE*****PI*ZZPAY03",
                        "AAA*N**79*C")
                    .text()));

    assertThat(answer.traces()).isEmpty();
    assertThat(answer.decision()).isNull();
    assertThat(answer.refusals()).containsExactly("79");
  }

  @Test
  void aRefusalOfTheMemberBelongsToTheEventBelow() {
    String[] all = UP_TO_THE_EVENT.clone();
    all[6] = "NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~AAA*N**75*C";

    AuthorizationAnswer answer =
        only(
            Samples.read(
                Interchange.authorizationAnswer().with(all).text().replace("SE*12*", "SE*13*")));

    assertThat(answer.traces()).containsExactly(TRACE);
    assertThat(answer.refusals()).containsExactly("75");
  }

  @Test
  void whatIsSaidAboutOneMemberIsNotToldToTheNext() {
    List<AuthorizationAnswer> answers =
        Samples.only(
            Samples.read(
                Interchange.authorizationAnswer()
                    .with(
                        "BHT*0007*11*" + TRACE + "*20261225*0930*18",
                        "HL*1**20*1",
                        "NM1*X3*2*QUIBBLE*****PI*ZZPAY03",
                        "HL*2*1*21*1",
                        "NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015",
                        "HL*3*2*22*0",
                        "AAA*N**75*C",
                        "HCR*A3**0F",
                        "MSG*ZZ ONLY FOR THE FIRST",
                        "HL*4*2*22*1",
                        "HL*5*4*EV*0",
                        "TRN*2*" + TRACE + "*9000000015")
                    .text()),
            AuthorizationAnswer.class);

    assertThat(answers).hasSize(2);
    assertThat(answers.getFirst().traces()).isEmpty();
    assertThat(answers.getFirst().refusals()).containsExactly("75");
    assertThat(answers.getLast().traces()).containsExactly(TRACE);
    assertThat(answers.getLast().refusals()).isEmpty();
    assertThat(answers.getLast().messages()).isEmpty();
    assertThat(answers.getLast().decision()).isNull();
  }

  @Test
  void aRefusalOfThePracticeIsToldToEachOfItsMembers() {
    String[] all = UP_TO_THE_EVENT.clone();
    all[4] = "NM1*1P*2*ZZ DEMO GROUP*****XX*9000000015~AAA*N**43*C";
    String text =
        Interchange.authorizationAnswer()
            .with(all)
            .text()
            .replaceFirst("SE\\*12\\*", "HL*5*2*22*1~HL*6*5*EV*0~TRN*2*ZZOTHER*9000000015~SE*16*");

    assertThat(Samples.only(Samples.read(text), AuthorizationAnswer.class))
        .extracting(AuthorizationAnswer::refusals)
        .containsExactly(List.of("43"), List.of("43"));
  }

  @Test
  void theDaysOfTheWholeRequestAreKept() {
    AuthorizationAnswer whole =
        only(answer("HCR*A1*ZZAUTH77", "DTP*AAH*D8*20270104", "DTP*007*RD8*20270104-20270131"));
    AuthorizationAnswer inTwo =
        only(answer("HCR*A1*ZZAUTH77", "DTP*007*D8*20270104", "DTP*036*D8*20270131"));

    assertThat(whole.from()).isEqualTo(FIRST);
    assertThat(whole.to()).isEqualTo(LocalDate.of(2027, 1, 31));
    assertThat(inTwo.from()).isEqualTo(FIRST);
    assertThat(inTwo.to()).isEqualTo(LocalDate.of(2027, 1, 31));
    assertThat(only(answer("HCR*A1*ZZAUTH77")).from()).isNull();
  }

  @Test
  void theDaysThatAreCertifiedWinOverTheDaysOfTheService() {
    AuthorizationAnswer answer =
        only(
            answer(
                "HCR*A1*ZZAUTH77",
                "HL*5*4*SS*0",
                "DTP*472*RD8*20270104-20270331",
                "DTP*036*D8*20270131",
                "SV1*HC:ZZ301**UN*1"));

    assertThat(answer.services().getFirst().from()).isEqualTo(FIRST);
    assertThat(answer.services().getFirst().to()).isEqualTo(LocalDate.of(2027, 1, 31));
    assertThat(answer.to()).isNull();
  }

  @Test
  void theCertifiedDaysOfTheWholeAnswerWinOverTheDaysThatWereAsked() {
    ServiceAnswer whole = serviceWithin("DTP*007*RD8*20270201-20270228");
    ServiceAnswer start = serviceWithin("DTP*007*D8*20270201");
    ServiceAnswer end = serviceWithin("DTP*036*D8*20270228");
    ServiceAnswer own = serviceWithin("DTP*007*RD8*20270201-20270228", "DTP*036*D8*20270215");

    assertThat(List.of(whole.from(), whole.to()))
        .containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28));
    assertThat(List.of(start.from(), start.to())).containsExactly(LocalDate.of(2027, 2, 1), LAST);
    assertThat(List.of(end.from(), end.to())).containsExactly(FIRST, LocalDate.of(2027, 2, 28));
    assertThat(List.of(own.from(), own.to()))
        .containsExactly(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 15));
  }

  private static ServiceAnswer serviceWithin(String daysOfTheWhole, String... ownDays) {
    List<String> segments = new ArrayList<>(List.of("HCR*A1*ZZAUTH77", daysOfTheWhole));
    segments.addAll(List.of("HL*5*4*SS*0", "DTP*472*RD8*20270104-20270331"));
    segments.addAll(List.of(ownDays));
    segments.add("SV1*HC:ZZ301**UN*1");
    return only(answer(segments.toArray(String[]::new))).services().getFirst();
  }

  @Test
  void anAnswerHoldsAHundredServicesAndTextsAtMost() {
    String[] rest =
        Stream.concat(
                Stream.of("HCR*A1*ZZAUTH77"),
                IntStream.range(0, 300)
                    .mapToObj(at -> "HL*%d*4*SS*0~SV1*HC:ZZ%d**UN*1~MSG*ZZ".formatted(at + 5, at)))
            .toArray(String[]::new);
    String text = String.join("~", rest);

    AuthorizationAnswer answer = only(answer(text.split("~")));

    assertThat(answer.services()).hasSize(100);
    assertThat(answer.messages()).hasSize(100);
  }

  @Test
  void aSegmentOfOthersIsKept() {
    List<X12Event> events = answer("HCR*A1*ZZAUTH77", "HSD*FL*80");

    assertThat(Samples.issueTypes(events)).containsOnly(Issue.Type.UNMODELLED_SEGMENT);
    assertThat(only(events).decision().number()).isEqualTo("ZZAUTH77");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "HL*5*4*SS*0~SV1*HC:ZZ301**UN*1.5",
        "HL*5*4*SS*0~DTP*472*RD8*20270131",
        "HL*5*4*SS*0~DTP*472*D8*20270231",
        "HL*5*3*SS*0"
      })
  void aWrongValueOrParentRefusesTheAnswer(String segments) {
    List<X12Event> events = answer(segments.split("~"));

    assertThat(Samples.only(events, TransactionEnd.class).getFirst().accepted()).isFalse();
  }

  @Test
  void refusesAMarkInANameAndWritesNothing() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Person wrong = new Person("TEST*ERSON", "WOBBLE", "", null, "", null);

    assertThatThrownBy(
            () ->
                new AuthorizationFileWriter()
                    .write(out, Samples.ENVELOPE, request(wrong, null, false)))
        .isInstanceOf(ContentException.class)
        .hasMessageContaining("subscriber.lastName");
    assertThat(out.size()).isZero();
  }

  @Test
  void hidesThePersonFromALog() {
    assertThat(request(WOBBLE, null, false).toString()).doesNotContain("TESTERSON", "ZZM0000001");
  }

  private static String text(String value) {
    return value == null ? "" : value;
  }

  private static AuthorizationAnswer only(List<X12Event> events) {
    assertThat(Samples.only(events, TransactionEnd.class).getFirst().accepted()).isTrue();
    List<AuthorizationAnswer> answers = Samples.only(events, AuthorizationAnswer.class);
    assertThat(answers).hasSize(1);
    return answers.getFirst();
  }

  private static List<X12Event> answer(String... rest) {
    String[] all = new String[UP_TO_THE_EVENT.length + rest.length];
    System.arraycopy(UP_TO_THE_EVENT, 0, all, 0, UP_TO_THE_EVENT.length);
    System.arraycopy(rest, 0, all, UP_TO_THE_EVENT.length, rest.length);
    return Samples.read(Interchange.authorizationAnswer().with(all).text());
  }

  private static AuthorizationRequest request(Person subscriber, Person patient, boolean urgent) {
    return new AuthorizationRequest(
        "QUIBBLE",
        "ZZPAY03",
        "ZZ DEMO GROUP",
        "9000000015",
        new AuthorizationRequest.Performer("ZZDOCTOR", "DEMO", "9000000056"),
        TRACE,
        "ZZM0000001",
        subscriber,
        patient,
        urgent,
        List.of(
            new AuthorizationRequest.Service("ZZ301", 2, FIRST, LAST),
            new AuthorizationRequest.Service("ZZ302", 1, FIRST, FIRST)));
  }

  private static String write(AuthorizationRequest request) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new AuthorizationFileWriter().write(out, Samples.ENVELOPE, request);
    return out.toString(StandardCharsets.US_ASCII);
  }
}
