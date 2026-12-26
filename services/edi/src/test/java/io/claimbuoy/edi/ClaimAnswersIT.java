package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, MovedClock.class, BatchLine.class, RoundTrips.class})
class ClaimAnswersIT {

  private static final String PAYER_NUMBER = "Z".repeat(50);

  @Autowired private Desk desk;
  @Autowired private BatchLine line;
  @Autowired private JdbcClient database;
  @Autowired private RoundTrips trips;

  private final UUID payer = UUID.randomUUID();
  private final UUID practice = UUID.randomUUID();
  private final SentClaims batch = SentClaims.of(practice, 2);
  private Office office;

  @BeforeEach
  void sendABatch() {
    office = desk.openFor(payer);
    line.send(office, payer, batch);
  }

  @Test
  void eachClaimIsToldToTheOneWhoBillsIt() {
    List<String> numbers = numbers(office, batch);

    reads(
        office,
        ClaimAnswerFile.of(
            7,
            ClaimAnswerFile.acceptedByPayer(numbers.get(0), PAYER_NUMBER),
            ClaimAnswerFile.rejected(numbers.get(1).toLowerCase(Locale.ROOT)),
            ClaimAnswerFile.rejected("ZZNOBODY")));

    List<JsonNode> told = told(office, "ClaimAcknowledged");
    assertThat(told)
        .extracting(one -> one.path("submissionId").asString())
        .containsExactlyInAnyOrderElementsOf(
            batch.submissions().stream().map(UUID::toString).toList());
    assertThat(of(told, batch.submissions().get(0)).path("payerClaimNumber").asString())
        .isEqualTo(PAYER_NUMBER);
    JsonNode rejected = of(told, batch.submissions().get(1));
    assertThat(rejected.has("payerClaimNumber")).isFalse();
    assertThat(rejected.path("date").asString()).isEqualTo("2026-12-26");
    assertThat(rejected.path("practiceId").asString()).isEqualTo(practice.toString());
    assertThat(rejected.path("statuses"))
        .singleElement()
        .satisfies(
            one -> {
              assertThat(one.size()).isEqualTo(3);
              assertThat(one.path("category").asString()).isEqualTo("ZZA3");
              assertThat(one.path("status").asString()).isEqualTo("ZZS01");
              assertThat(one.path("entity").asString()).isEqualTo("IL");
            });
    assertThat(states(office)).containsExactlyInAnyOrder("MATCHED", "MATCHED", "UNMATCHED");
    assertThat(desk.states(office)).containsExactly("SENT", "PROCESSED");
  }

  @Test
  void theAnswerIsAboutTheClaimAndHasItsKey() {
    reads(office, ClaimAnswerFile.of(7, ClaimAnswerFile.accepted(numbers(office, batch).get(0))));

    JsonNode told = told(office, "ClaimAcknowledged").getFirst();
    String key =
        desk.read(
            office,
            () ->
                database
                    .sql("select msg_key from outbox where type = 'ClaimAcknowledged'")
                    .query(String.class)
                    .single());
    assertThat(key).isEqualTo(office.tenant() + ":" + told.path("claimId").asString());
  }

  @ParameterizedTest
  @CsvSource({"A, BatchAccepted", "E, BatchAccepted", "R, BatchRejected", "W, BatchRejected"})
  void aSyntaxAnswerIsAboutTheWholeBatch(String code, String event) {
    reads(office, syntaxAnswer(7, code));

    List<JsonNode> told = told(office, event);
    assertThat(told).singleElement().satisfies(this::isAboutTheBatch);
    if (event.equals("BatchRejected")) {
      assertThat(told.getFirst().path("stage").asString()).isEqualTo("SYNTAX");
      assertThat(told.getFirst().path("issues").toString()).isEqualTo("[\"CLM @22:2 1\"]");
    }
  }

  @Test
  void aGroupThatIsRejectedAsAWholeRejectsTheBatch() {
    String text = new String(syntaxAnswer(7, "R"), US_ASCII);
    int from = text.indexOf("AK2*");
    String whole =
        text.substring(0, from) + text.substring(text.indexOf("AK9*")).replace("SE*8*", "SE*4*");

    reads(office, whole.getBytes(US_ASCII));

    assertThat(told(office, "BatchRejected")).singleElement().satisfies(this::isAboutTheBatch);
  }

  @ParameterizedTest
  @CsvSource({"A, 0", "E, 0", "R, 1"})
  void onlyARejectedEnvelopeRejectsTheBatch(String code, int events) {
    reads(office, envelopeAnswer(7, code));

    List<JsonNode> told = told(office, "BatchRejected");
    assertThat(told).hasSize(events).allSatisfy(this::isAboutTheBatch);
    assertThat(told).allMatch(one -> one.path("stage").asString().equals("ENVELOPE"));
    assertThat(told(office, "BatchAccepted")).isEmpty();
  }

  @Test
  void anotherPartnerAndAnotherTenantCannotAnswerForUs() {
    String number = numbers(office, batch).getFirst();
    for (Office stranger : List.of(desk.open(office.tenant()), desk.open())) {
      reads(stranger, ClaimAnswerFile.of(7, ClaimAnswerFile.rejected(number)));
      reads(stranger, syntaxAnswer(8, "R"));
      reads(stranger, envelopeAnswer(9, "R"));
    }

    assertThat(told(office, "ClaimAcknowledged")).isEmpty();
    assertThat(told(office, "BatchRejected")).isEmpty();
  }

  @Test
  void anAnswerWithBrokenLevelsWaitsForAPersonAndMovesNoClaim() {
    List<String> claims = numbers(office, batch).stream().map(ClaimAnswerFile::rejected).toList();

    reads(office, ClaimAnswerFile.under(7, 2, claims));

    assertThat(desk.states(office)).containsExactly("SENT", "QUARANTINED");
    assertThat(told(office, "ClaimAcknowledged")).isEmpty();
    assertThat(states(office)).isEmpty();
  }

  @Test
  void fiftyClaimsAreMatchedAsOneIs() {
    SentClaims many = SentClaims.of(practice, 50);
    line.send(office, payer, many);
    List<String> numbers = numbers(office, many);
    int one = matching(7, numbers.subList(0, 1));

    int all = matching(8, numbers);

    assertThat(all).as("%s", trips.seen()).isEqualTo(one);
    assertThat(told(office, "ClaimAcknowledged")).hasSize(51);
  }

  private int matching(int number, List<String> claims) {
    List<String> answers = new ArrayList<>();
    IntStream.range(0, claims.size())
        .forEach(at -> answers.add(ClaimAnswerFile.accepted(claims.get(at))));
    UUID file = desk.received(office, ClaimAnswerFile.of(number, answers.toArray(String[]::new)));
    return trips.during(() -> desk.process(office, file));
  }

  private void isAboutTheBatch(JsonNode told) {
    assertThat(told.path("batchId").asString()).isEqualTo(batch.batch().toString());
    assertThat(told.path("practiceId").asString()).isEqualTo(practice.toString());
  }

  private void reads(Office at, byte[] file) {
    desk.process(at, desk.received(at, file));
  }

  private static JsonNode of(List<JsonNode> told, UUID submission) {
    return told.stream()
        .filter(one -> one.path("submissionId").asString().equals(submission.toString()))
        .findFirst()
        .orElseThrow();
  }

  private List<JsonNode> told(Office at, String type) {
    List<String> all = line.told(at);
    assertThat(all)
        .allSatisfy(one -> assertThat(EventContract.faults("cb.edi.answer.v1", one)).isEmpty());
    return all.stream()
        .map(JsonMapper.shared()::readTree)
        .filter(one -> one.path("eventType").asString().equals(type))
        .map(one -> one.path("payload"))
        .toList();
  }

  private List<String> states(Office at) {
    return desk.read(
        at,
        () ->
            database
                .sql("select match_state from ack_result where kind = '277CA'")
                .query(String.class)
                .list());
  }

  private List<String> numbers(Office at, SentClaims sent) {
    return desk.read(
        at,
        () ->
            sent.submissions().stream()
                .map(
                    submission ->
                        database
                            .sql("select pcn from outbound_claim where submission_id = ?")
                            .param(submission)
                            .query(String.class)
                            .single())
                .toList());
  }

  private static byte[] syntaxAnswer(int number, String code) {
    return Desk.envelope(
        number,
        false,
        "FA",
        "005010X231A1",
        """
        ST*999*0001*005010X231A1~
        AK1*HC*1*005010X222A1~
        AK2*837*000000001*005010X222A1~
        %sIK5*%s~
        AK9*%s*1*1*%d~
        SE*%d*0001~
        """
            .formatted(
                code.equals("R") || code.equals("W") ? "IK3*CLM*22**8~\nIK4*2*782*1~\n" : "",
                code,
                code,
                code.equals("A") || code.equals("E") ? 1 : 0,
                code.equals("R") || code.equals("W") ? 8 : 6));
  }

  private static byte[] envelopeAnswer(int number, String code) {
    String envelope = new String(Desk.answer(number, "0001"), US_ASCII);
    return (envelope.substring(0, envelope.indexOf("GS*"))
            + "TA1*000000001*261226*1015*%s*001~\nIEA*0*%09d~\n".formatted(code, number))
        .getBytes(US_ASCII);
  }
}
