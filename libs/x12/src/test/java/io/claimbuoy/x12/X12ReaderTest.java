package io.claimbuoy.x12;

import static io.claimbuoy.x12.Issue.Type.CONTROL_MISMATCH;
import static io.claimbuoy.x12.Issue.Type.CONTROL_NUMBER_REPEATED;
import static io.claimbuoy.x12.Issue.Type.ENVELOPE_INVALID;
import static io.claimbuoy.x12.Issue.Type.INCOMPLETE_INTERCHANGE;
import static io.claimbuoy.x12.Issue.Type.LEVEL_PARENT_INVALID;
import static io.claimbuoy.x12.Issue.Type.LIMIT_EXCEEDED;
import static io.claimbuoy.x12.Issue.Type.PRODUCTION_FLAG;
import static io.claimbuoy.x12.Issue.Type.SYNTAX;
import static io.claimbuoy.x12.Issue.Type.UNMODELLED_SEGMENT;
import static io.claimbuoy.x12.Issue.Type.UNSUPPORTED_TRANSACTION;
import static io.claimbuoy.x12.Issue.Type.VALUE_INVALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.x12.X12Event.GroupEnd;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.SubmittedClaim;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class X12ReaderTest {
  private static final String CLAIMS =
      Samples.write(Samples.file(Samples.childClaim(), Samples.ownClaim()));
  private static final String REMIT = Remits.file("80", Remits.SIMPLE);

  @Test
  void deliversTheClaimsInsideTheirEnvelope() {
    List<X12Event> events = Samples.read(CLAIMS);

    assertThat(events.getFirst()).isEqualTo(new InterchangeStart(Samples.ENVELOPE));
    assertThat(events.getLast()).isEqualTo(new InterchangeEnd(41, true));
    assertThat(Samples.only(events, SubmittedClaim.class))
        .containsExactly(
            new SubmittedClaim(1, Samples.childClaim()), new SubmittedClaim(2, Samples.ownClaim()));
    assertThat(Samples.issueTypes(events)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"MIA*0*1", "ZZX*PRIVATE:PART*2"})
  void keepsUnmodelledSegment(String segment) {
    String text = recount(REMIT.replace("~SVC*", "~" + segment + "~SVC*"));

    List<X12Event> events = Samples.read(text);

    Issue issue = Samples.only(events, Issue.class).getFirst();
    assertThat(issue.type()).isEqualTo(UNMODELLED_SEGMENT);
    assertThat(issue.raw()).isEqualTo(segment);
    assertThat(issue.reference()).isEqualTo("CB-CLAIMPAY");
    assertThat(issue).asString().doesNotContain("PRIVATE");
    assertThat(Samples.issueTypes(events)).hasSize(1);
    assertThat(Samples.only(events, RemitClaim.class))
        .containsExactlyElementsOf(Samples.only(Samples.read(REMIT), RemitClaim.class));
    assertAccepted(events, true);
  }

  @Test
  void refusesProductionFlag() {
    String text =
        Interchange.remittance().production().with(Remits.body("80", Remits.SIMPLE)).text();

    assertThat(Samples.read(text))
        .containsExactly(new Issue(PRODUCTION_FLAG, "USAGE", "", 0, 0, ""));
  }

  @Test
  void stopsAtLimitOfTheLines() {
    String[] claim =
        IntStream.range(0, X12Reader.MOST_LINES + 1)
            .mapToObj(i -> i == 0 ? "CLP*PCN1*1*5000*5000**12*ZZICN1" : "SVC*HC:ZZ1*1*1**1")
            .toArray(String[]::new);

    List<X12Event> events = Samples.read(Remits.file("5000", claim));

    assertThat(Samples.issueTypes(events)).startsWith(LIMIT_EXCEEDED);
    assertThat(Samples.only(events, RemitClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @Test
  void stopsAtLimitOfSegmentAndElement() {
    assertStopped(REMIT.replace("ZZ DESK", "A".repeat(1001)), "ELEMENT");
    assertStopped(REMIT.replace("ZZ DESK", ("A".repeat(900) + "*").repeat(3)), "SEGMENT");
  }

  @Test
  @Timeout(60)
  void stopsAtLimitOfTheFileAndNeverReadsAnEndlessSegment() throws IOException {
    CountingStream endless = new CountingStream(REMIT.substring(0, 300), "A");
    CountingStream longFile =
        new CountingStream(
            REMIT.substring(0, REMIT.indexOf("LX*1~")),
            "K3*" + "A".repeat(900) + "*" + "A".repeat(900) + "~");

    assertThat(readAll(endless)).extracting("type").contains(LIMIT_EXCEEDED);
    assertThat(endless.count).isLessThan(200_000);
    assertThat(readAll(longFile))
        .last()
        .extracting("type", "detail")
        .containsExactly(LIMIT_EXCEEDED, "FILE");
    assertThat(longFile.count).isLessThan(GuardedInput.MOST_BYTES + 200_000L);
  }

  @Test
  @Timeout(60)
  void stopsAfterAThousandIssues() {
    String text = REMIT.replace("CAS*CO*ZZ001*50~", "CAS*CO*ZZ001*X~".repeat(3000));

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).hasSizeLessThan(1010).contains(LIMIT_EXCEEDED);
    assertAccepted(events, false);
  }

  @Test
  void reportsMissingPayerLoop() {
    String text = recount(CLAIMS.replace("NM1*PR*2*ZZ PAYER ONE*****PI*ZZPAY01~", ""));

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.only(events, Issue.class))
        .extracting(Issue::type, Issue::reference)
        .contains(Tuple.tuple(SYNTAX, "CB-PAYER"));
    assertThat(Samples.only(events, SubmittedClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HL*3*3*23", "HL*3*99*23", "HL*2*2*23", "HL*3*1*23", "HL*3**23"})
  void refusesWrongLevelParent(String level) {
    String text = CLAIMS.replace("HL*3*2*23", level);
    assertThat(text).isNotEqualTo(CLAIMS);

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(LEVEL_PARENT_INVALID);
    assertThat(Samples.only(events, SubmittedClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @Test
  @Timeout(20)
  void survivesTenThousandNestedLevels() {
    StringBuilder levels = new StringBuilder();
    for (int i = 4; i < 10_004; i++) {
      levels.append("HL*%d*%d*23*1~PAT*19~".formatted(i, i - 1));
    }
    String text = CLAIMS.replace("HL*3*2*23*0~", "HL*3*2*23*1~" + levels);

    assertAccepted(Samples.read(text), false);
  }

  @Test
  void aCutFileIsNeverComplete() {
    for (int length = 106; length < REMIT.length(); length++) {
      List<X12Event> events = Samples.read(REMIT.substring(0, length));

      assertThat(Samples.issueTypes(events))
          .as("cut at %d", length)
          .contains(INCOMPLETE_INTERCHANGE);
      assertThat(events.getLast()).isEqualTo(new InterchangeEnd(1, false));
    }
  }

  @ParameterizedTest
  @CsvSource({
    "~SE*18*,~SE*17*,TRANSACTION",
    "*0001~GE,*0002~GE,TRANSACTION",
    "~GE*1*1~,~GE*2*1~,GROUP",
    "~GE*1*1~,~GE*1*2~,GROUP",
    "~IEA*1*,~IEA*2*,INTERCHANGE",
    "~IEA*1*000000001~,~IEA*1*000000002~,INTERCHANGE"
  })
  void aWrongCountRefusesItsLevel(String from, String to, String level) {
    assertThat(REMIT).contains(from);

    List<X12Event> events = Samples.read(REMIT.replace(from, to));

    assertThat(Samples.issueTypes(events)).containsOnly(CONTROL_MISMATCH).hasSize(1);
    assertRefused(events, level);
  }

  @ParameterizedTest
  @CsvSource({
    "*0001*005010X221A1~,*1*005010X221A1~,TRANSACTION",
    "*0001*005010X221A1~,*0001*005010X221A1*Z~,TRANSACTION",
    "~GS*HP*ZZPAYER*,~GS*HP*Z*,GROUP",
    "~GS*HP*ZZPAYER*,~GS*HP**,GROUP"
  })
  void anErrorInAnOpeningSegmentRefusesTheLevelItOpens(String from, String to, String level) {
    String text = REMIT.replace(from, to);
    if (to.startsWith("*1*")) {
      text = text.replace("*0001~GE", "*1~GE");
    }
    assertThat(text).isNotEqualTo(REMIT);

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(SYNTAX);
    assertRefused(events, level);
  }

  @Test
  void aTransactionOfAnotherVersionThanItsGroupIsRefused() {
    List<X12Event> events =
        Samples.read(REMIT.replace("*0001*005010X221A1~", "*0001*005010X222A1~"));

    assertThat(Samples.only(events, Issue.class))
        .containsExactly(new Issue(CONTROL_MISMATCH, "VERSION", "", 3, 0, ""));
    assertRefused(events, "TRANSACTION");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"CAS*CO*ZZ001*5", "CLP*PCN9*1*1*1", "PER*BL*ZZ DESK", "GS*HP", "TRN*1*ZZ"})
  void aKnownSegmentInTheWrongPlaceRefusesTheTransaction(String segment) {
    String text = recount(REMIT.replace("~REF*6R*L1~", "~REF*6R*L1~" + segment + "~"));
    if (segment.startsWith("CLP")) {
      text = recount(REMIT.replace("~LX*1~", "~" + segment + "~LX*1~"));
    }

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(SYNTAX).doesNotContain(UNMODELLED_SEGMENT);
    assertThat(Samples.only(events, TransactionEnd.class))
        .extracting(TransactionEnd::accepted)
        .containsOnly(false);
  }

  @Test
  void aClaimUnderAnExtraLevelIsNotSkipped() {
    String text =
        recount(
            CLAIMS
                .replace("~HL*3*2*23*0~", "~HL*3*2*23*0~HL*4**20*1~")
                .replace("HL*4*1*22", "HL*5*1*22"));

    assertAccepted(Samples.read(text), false);
  }

  @ParameterizedTest
  @CsvSource({"ST*,GROUP", "GE*,TRANSACTION", "IEA*,GROUP", "GS*,INTERCHANGE"})
  void aSegmentOutsideOfATransactionIsNeverSkipped(String before, String level) {
    List<X12Event> events = Samples.read(REMIT.replace("~" + before, "~ZZX*1~" + before));

    assertThat(Samples.issueTypes(events)).containsExactly(SYNTAX);
    assertRefused(events, level);
  }

  @Test
  void anUnmodelledSegmentKeepsItsOwnDelimitersAndRepetitions() {
    String text =
        recount(REMIT.replace("~SVC*", "~ZZX*A^B:C^D**2~SVC*"))
            .replace('*', '|')
            .replace(':', '>')
            .replace('^', '!');

    assertThat(Samples.only(Samples.read(text), Issue.class))
        .extracting(Issue::raw)
        .containsExactly("ZZX|A!B>C!D||2");
  }

  @Test
  void endlessUnmodelledSegmentsAreListedUpToALimitAndTheClaimsStillCount() {
    int many = X12Reader.MOST_UNMODELLED + 50;
    String text = recount(REMIT.replace("~SVC*", "~" + "ZZX*1~".repeat(many) + "SVC*"));

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.only(events, Issue.class))
        .hasSize(X12Reader.MOST_UNMODELLED + 1)
        .last()
        .extracting(Issue::type, Issue::detail, Issue::raw)
        .containsExactly(UNMODELLED_SEGMENT, "MORE", "");
    assertThat(Samples.only(events, RemitClaim.class)).hasSize(1);
    assertAccepted(events, true);
  }

  @Test
  void aWrongAmountIsReportedAtItsOwnSegment() {
    List<X12Event> events =
        Samples.read(REMIT.replace("CLP*PCN1*1*150*80*20*", "CLP*PCN1*1*150*80.001*20*"));

    assertThat(Samples.only(events, Issue.class))
        .containsExactly(new Issue(VALUE_INVALID, "CLP", "CLP", 13, 4, ""));
  }

  @ParameterizedTest
  @CsvSource({
    "CAS*CO*ZZ001*50,CAS*CO*ZZ001*50***20",
    "CAS*CO*ZZ001*50,CAS*CO*ZZ001*50**ZZ002",
    "CAS*CO*ZZ001*50,CAS*CO*ZZ001*50****2"
  })
  void halfAnAdjustmentIsNeverDropped(String from, String to) {
    List<X12Event> events = Samples.read(REMIT.replace(from + "~", to + "~"));

    assertThat(Samples.issueTypes(events)).contains(VALUE_INVALID);
    assertThat(Samples.only(events, RemitClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"PLB*9000000015*20261231*WO:ZZ1*20**-5", "PLB*9000000015*20261231*WO:ZZ1*20*WO"})
  void halfAProviderAdjustmentIsNeverDropped(String segment) {
    List<X12Event> events = Samples.read(Remits.file("60", Remits.SIMPLE, new String[] {segment}));

    assertThat(Samples.issueTypes(events)).contains(VALUE_INVALID);
    assertAccepted(events, false);
  }

  @Test
  void anUnknownTransactionTypeIsNotRepeatedInTheIssue() {
    List<X12Event> events = Samples.read(REMIT.replace("ST*835*", "ST*820*"));

    assertThat(Samples.only(events, Issue.class))
        .extracting(Issue::type, Issue::detail)
        .containsExactly(Tuple.tuple(UNSUPPORTED_TRANSACTION, "ST"));
  }

  @Test
  void readsTheMostLinesOfAClaim() {
    String[] claim =
        IntStream.range(0, X12Reader.MOST_LINES)
            .mapToObj(i -> i == 0 ? "CLP*PCN1*1*4999*4999**12*ZZICN1" : "SVC*HC:ZZ1*1*1**1")
            .toArray(String[]::new);

    List<X12Event> events = Samples.read(Remits.file("4999", claim));

    assertThat(Samples.issueTypes(events)).isEmpty();
    assertThat(Samples.only(events, RemitClaim.class).getFirst().lines()).hasSize(4999);
    assertAccepted(events, true);
  }

  @Test
  void aMissingTrailerDoesNotLetTheNextInterchangePassUnseen() {
    String cut = REMIT.substring(0, REMIT.indexOf("IEA*"));

    List<X12Event> events = Samples.read(cut + REMIT);

    assertThat(Samples.issueTypes(events)).isNotEmpty();
    assertThat(Samples.only(events, InterchangeEnd.class).getFirst().accepted()).isFalse();
  }

  @Test
  void aRepeatedTransactionNumberIsRefused() {
    String[] body = Remits.body("80", Remits.SIMPLE);
    String text =
        Interchange.remittance().withControl("0001", body).withControl("0001", body).text();

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(CONTROL_NUMBER_REPEATED);
    assertThat(Samples.only(events, TransactionEnd.class))
        .extracting(TransactionEnd::accepted)
        .containsExactly(true, false);
    assertThat(Samples.only(events, RemitClaim.class)).hasSize(1);
  }

  @Test
  void anUnknownTransactionIsRefusedAndTheNextOneCounts() {
    String text = REMIT.replace("ST*835*", "ST*820*") + REMIT;

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(UNSUPPORTED_TRANSACTION);
    assertThat(Samples.only(events, TransactionEnd.class))
        .extracting(TransactionEnd::accepted)
        .containsExactly(false, true);
  }

  @Test
  void aTransactionInsideATransactionIsRefused() {
    String text = REMIT.replace("~LX*1~", "~ST*835*0002*005010X221A1~LX*1~");

    List<X12Event> events = Samples.read(text);

    assertThat(Samples.issueTypes(events)).contains(SYNTAX);
    assertThat(Samples.only(events, RemitClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @Test
  void anEnvelopeWithAnImpossibleDateDeliversNothing() {
    List<X12Event> events = Samples.read(REMIT.replace("*261224*0930*^", "*261324*0930*^"));

    assertThat(events)
        .hasSameSizeAs(Samples.only(events, Issue.class))
        .contains(new Issue(VALUE_INVALID, "ISA", "ISA", 1, 9, ""));
  }

  @Test
  void bytesOutsideTheBasicSetDoNotLoseTheFile() {
    byte[] file = REMIT.replace("CHILD", "CH\u00c9LD").getBytes(StandardCharsets.ISO_8859_1);

    List<X12Event> events = Samples.read(file);

    assertThat(Samples.only(events, RemitClaim.class).getFirst().patientFirstName())
        .isEqualTo("CH\u00c9LD");
    assertAccepted(events, true);
  }

  @ParameterizedTest
  @ValueSource(strings = {"garbage", "", "ISA*00*", "ISA"})
  void theFirstInterchangeCountsWhenTheSecondIsBroken(String second) {
    List<X12Event> events = Samples.read(REMIT + "\n" + second);

    assertThat(Samples.only(events, InterchangeEnd.class))
        .containsExactly(new InterchangeEnd(1, true));
    assertThat(Samples.only(events, RemitClaim.class)).hasSize(1);
    assertThat(Samples.issueTypes(events))
        .containsExactlyElementsOf(second.isEmpty() ? List.of() : List.of(ENVELOPE_INVALID));
  }

  @Test
  void theFirstInterchangeCountsWhenTheSecondIsCutInTheMiddle() {
    List<X12Event> events = Samples.read(REMIT + REMIT.substring(0, 400));

    assertThat(Samples.only(events, InterchangeEnd.class))
        .extracting(InterchangeEnd::accepted)
        .containsExactly(true, false);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        "~~~~~~",
        "****************",
        "*:^~*:^~",
        "\u0000",
        "ISA",
        "<html></html>"
      })
  void refusesWhatIsNoInterchange(String text) {
    assertThat(Samples.issueTypes(Samples.read(text))).containsExactly(ENVELOPE_INVALID);
  }

  @Test
  void refusesAnEnvelopeOfTheWrongShape() {
    assertEnvelopeRefused(REMIT.substring(0, 50) + REMIT.substring(51));
    assertEnvelopeRefused(REMIT.substring(0, 105));
    assertEnvelopeRefused(REMIT.replace('*', 'A'));
    assertEnvelopeRefused(REMIT.replace('~', '1'));
    assertEnvelopeRefused(REMIT.replace('~', '*'));
    assertEnvelopeRefused(REMIT.replace("*0*T*:", "*0*X*:"));
    assertEnvelopeRefused(REMIT.replace("*^*00501*", "*^*00401*"));
    assertEnvelopeRefused("\u00ef\u00bb\u00bf" + REMIT);
  }

  @ParameterizedTest
  @ValueSource(strings = {"1E9", "9999999999999999999", "٨٠", "8O", "80.001", "+80", "8 0"})
  void refusesAnAmountThatIsNoAmount(String amount) {
    List<X12Event> events =
        Samples.read(
            REMIT.replace("SVC*HC:ZZ101:Z1*150*80*", "SVC*HC:ZZ101:Z1*150*" + amount + "*"));

    assertThat(Samples.issueTypes(events)).isNotEmpty();
    assertThat(Samples.only(events, RemitClaim.class)).isEmpty();
    assertAccepted(events, false);
  }

  @ParameterizedTest
  @CsvSource({"-0,0", ".5,50", "80.10,8010"})
  void readsAnAmountInItsOtherSpellings(String amount, long cents) {
    List<X12Event> events =
        Samples.read(
            REMIT.replace("SVC*HC:ZZ101:Z1*150*80*", "SVC*HC:ZZ101:Z1*150*" + amount + "*"));

    assertThat(Samples.only(events, RemitClaim.class).getFirst().lines().getFirst().paidCents())
        .isEqualTo(cents);
  }

  @Test
  void aRemittanceThatTakesMoneyIsNotReadAsAPayment() {
    List<X12Event> events = Samples.read(REMIT.replace("BPR*I*80*C*", "BPR*I*80*D*"));

    assertThat(Samples.issueTypes(events)).contains(VALUE_INVALID);
    assertAccepted(events, false);
  }

  @Test
  void noEventShowsATaxNumberOrAPersonInItsText() {
    assertThat(Samples.read(CLAIMS).toString())
        .doesNotContain("009999999", "ZZDEMO", "CHILD", "ZZM1", "20200101", "2020-01-01");
    assertThat(Samples.childClaim().provider().toString()).doesNotContain("009999999");
  }

  @Test
  void aNulByteEndsTheReading() {
    List<X12Event> events = Samples.read(REMIT.replace("ZZ DESK", "ZZ\u0000DESK"));

    assertThat(Samples.issueTypes(events)).contains(SYNTAX);
    assertThat(events.getLast()).isEqualTo(new InterchangeEnd(1, false));
  }

  @Test
  void acceptsOtherDelimitersAndLineBreaks() {
    String text = REMIT.replace('*', '|').replace(':', '>').replace("~", "~\r\n");

    assertThat(Samples.only(Samples.read(text), RemitClaim.class))
        .containsExactlyElementsOf(Samples.only(Samples.read(REMIT), RemitClaim.class));
    assertAccepted(Samples.read(text), true);
  }

  @Test
  void aBrokenSourceIsNotABrokenFile() {
    InputStream failing =
        new InputStream() {
          private int at;

          @Override
          public int read() throws IOException {
            if (at == 400) {
              throw new IOException("gone");
            }
            return REMIT.charAt(at++);
          }
        };

    assertThatThrownBy(() -> new X12Reader().read(failing, event -> {}))
        .isInstanceOf(IOException.class)
        .hasMessage("gone");
  }

  @Test
  void aFailureOfTheHandlerIsPassedOn() {
    assertThatThrownBy(
            () ->
                new X12Reader()
                    .read(
                        new ByteArrayInputStream(REMIT.getBytes(StandardCharsets.US_ASCII)),
                        event -> {
                          throw new IllegalStateException("mine");
                        }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("mine");
  }

  private static void assertStopped(String text, String limit) {
    List<X12Event> events = Samples.read(text);

    assertThat(Samples.only(events, Issue.class))
        .extracting(Issue::type, Issue::detail)
        .contains(Tuple.tuple(LIMIT_EXCEEDED, limit));
    assertAccepted(events, false);
  }

  private static void assertRefused(List<X12Event> events, String level) {
    assertThat(Samples.only(events, TransactionEnd.class))
        .extracting(TransactionEnd::accepted)
        .containsExactly(!level.equals("TRANSACTION"));
    assertThat(Samples.only(events, GroupEnd.class))
        .extracting(GroupEnd::accepted)
        .containsExactly(!level.equals("GROUP"));
    assertThat(Samples.only(events, InterchangeEnd.class))
        .extracting(InterchangeEnd::accepted)
        .containsExactly(!level.equals("INTERCHANGE"));
  }

  private static void assertEnvelopeRefused(String text) {
    assertThat(Samples.issueTypes(Samples.read(text))).containsExactly(ENVELOPE_INVALID);
  }

  private static void assertAccepted(List<X12Event> events, boolean accepted) {
    assertThat(Samples.only(events, TransactionEnd.class))
        .extracting(TransactionEnd::accepted)
        .containsExactly(accepted);
  }

  static String recount(String text) {
    int start = text.indexOf("~ST*") + 1;
    int end = text.indexOf("~SE*") + 1;
    long count = text.substring(start, end).chars().filter(c -> c == '~').count() + 1;
    return text.substring(0, end) + "SE*" + count + text.substring(text.indexOf('*', end + 3));
  }

  @Test
  void aSourceThatBreaksIsNoBrokenFile() {
    InputStream source =
        new SequenceInputStream(
            new ByteArrayInputStream(REMIT.substring(0, 300).getBytes()),
            new InputStream() {
              @Override
              public int read() {
                throw new IllegalStateException("the store is away");
              }
            });

    assertThatThrownBy(() -> readAll(source))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("the store is away");
  }

  private static List<X12Event> readAll(InputStream in) throws IOException {
    List<X12Event> issues = new ArrayList<>();
    new X12Reader()
        .read(
            in,
            event -> {
              if (event instanceof Issue) {
                issues.add(event);
              }
            });
    return issues;
  }

  private static final class CountingStream extends InputStream {
    private final byte[] head;
    private final byte[] tail;
    private long count;

    CountingStream(String head, String tail) {
      this.head = head.getBytes(StandardCharsets.US_ASCII);
      this.tail = tail.getBytes(StandardCharsets.US_ASCII);
    }

    @Override
    public int read() {
      int value =
          count < head.length
              ? head[(int) count]
              : tail[(int) ((count - head.length) % tail.length)];
      count++;
      return value;
    }

    @Override
    public int available() {
      return Integer.MAX_VALUE;
    }
  }
}
