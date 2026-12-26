package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class AckIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private MeterRegistry metrics;
  @Autowired private List<EventReader> readers;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.listStatuses();
  }

  @Test
  void theClearinghouseAndThenThePayerTakeTheClaim() {
    UUID claim = sent();

    office.accepted(office.newest(claim));
    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_CLEARINGHOUSE");
    office.acceptedByPayer(office.newest(claim), "Z".repeat(50));

    JsonNode shown = office.view(claim);
    assertThat(shown.path("head").path("state").asString()).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(shown.path("payerClaimNumber").asString()).isEqualTo("Z".repeat(50));
    assertThat(office.submissions(claim)).containsExactly("1 1 ACCEPTED_BY_PAYER");
    assertThat(shown.path("events").findValuesAsString("reason"))
        .contains("Demo accepted (ZZA2): Demo waits for review (ZZS02)");
    assertThat(office.events(claim))
        .endsWith(
            "ClaimStateChanged ACCEPTED_BY_CLEARINGHOUSE", "ClaimStateChanged ACCEPTED_BY_PAYER");
  }

  @Test
  void aRejectedClaimNamesItsReasonAndIsSentAgainAsANewOne() {
    UUID claim = sent();
    double before = count("FRONT_DOOR");

    office.rejected(office.newest(claim));

    JsonNode head = office.view(claim).path("head");
    assertThat(head.path("state").asString()).isEqualTo("REJECTED");
    assertThat(head.path("reject").path("stage").asString()).isEqualTo("FRONT_DOOR");
    assertThat(head.path("reject").path("codes").toString()).isEqualTo("[\"ZZA3:ZZS01:IL\"]");
    assertThat(head.path("reject").path("reason").asString())
        .isEqualTo("Demo rejected (ZZA3): Demo member not found (ZZS01)");
    assertThat(head.path("deadline").asString()).isEqualTo("OPEN");
    assertThat(count("FRONT_DOOR") - before).isEqualTo(1);
    assertThat(rejected("")).containsExactly(claim.toString());
    assertThat(rejected("&rejectCode=ZZA3:ZZS01:IL")).containsExactly(claim.toString());
    assertThat(rejected("&rejectCode=ZZA3")).isEmpty();
    JsonNode groups =
        office
            .biller
            .get(AuthOffice.ROOT + "claim-rejects?practiceId=" + office.clinic.practice)
            .body()
            .path("items");
    assertThat(groups)
        .singleElement()
        .satisfies(
            one -> {
              assertThat(one.path("code").asString()).isEqualTo("ZZA3:ZZS01:IL");
              assertThat(one.path("claims").asInt()).isEqualTo(1);
              assertThat(one.path("chargeCents").asLong()).isEqualTo(15_000);
            });

    office.biller.send("POST", ClaimOffice.CLAIMS + "/" + claim + "/scrub", "");
    assertThat(office.state(claim)).isEqualTo("READY");
    assertThat(rejected("")).containsExactly(claim.toString());
    office.queued(claim);

    assertThat(office.submissions(claim)).containsExactly("1 1 REJECTED", "2 1 QUEUED");
    assertThat(rejected("")).isEmpty();
    assertThat(office.view(claim).path("head").has("reject")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void anAnswerMayComeBeforeTheFileIsKnownAsSent(boolean isGood) {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);
    if (isGood) {
      office.acceptedByPayer(office.newest(claim), "ZZPCN1");
    } else {
      office.rejected(office.newest(claim));
    }
    office.tell("BatchSent", batch, Map.of());

    String state = isGood ? "ACCEPTED_BY_PAYER" : "REJECTED";
    assertThat(office.state(claim)).isEqualTo(state);
    assertThat(office.submissions(claim)).containsExactly("1 1 " + state);
    assertThat(office.events(claim)).filteredOn("ClaimSubmitted"::equals).hasSize(1);
    assertThat(office.events(claim)).doesNotContain("ClaimStateChanged SUBMITTED");
    assertThat(office.batch(batch)).isEqualTo("SENT 1 0 0 0");
  }

  @Test
  void lateClearinghouseAcceptIgnored() {
    UUID claim = sent();
    office.rejected(office.newest(claim));

    office.accepted(office.newest(claim));

    assertThat(office.state(claim)).isEqualTo("REJECTED");
    assertThat(office.submissions(claim)).containsExactly("1 1 REJECTED");
    assertThat(kinds(claim)).endsWith("ANSWER_REJECTED", "ANSWER_ACCEPTED");
  }

  @Test
  void rejectAfterPayerAcceptRaisesTask() {
    UUID claim = sent();
    office.acceptedByPayer(office.newest(claim), "ZZPCN1");

    office.rejected(office.newest(claim));

    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(task(claim)).isEqualTo("ANSWER_CONFLICT");
    assertThat(rejected("")).isEmpty();
  }

  @Test
  void aPayerThatTakesARejectedClaimAfterAllIsBelieved() {
    UUID claim = sent();
    office.rejected(office.newest(claim));
    office.biller.send("POST", ClaimOffice.CLAIMS + "/" + claim + "/scrub", "");

    office.acceptedByPayer(office.newest(claim), "ZZPCN1");

    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(task(claim)).isEmpty();
    assertThat(rejected("")).isEmpty();
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
  }

  @Test
  void aSecondLiveClaimIsATaskThatNothingCovers() {
    UUID claim = sent();
    UUID first = office.newest(claim);
    office.rejected(first);
    office.biller.send("POST", ClaimOffice.CLAIMS + "/" + claim + "/scrub", "");
    office.tell("BatchSent", office.queued(claim), Map.of());

    office.acceptedByPayer(first, "ZZPCN1");
    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
    assertThat(task(claim)).isEqualTo("TWO_LIVE_CLAIMS");
    office.tell(office.answer(office.newest(claim), Map.of(), ClaimOffice.status("ZZX9", "", "")));

    assertThat(task(claim)).isEqualTo("TWO_LIVE_CLAIMS");
    assertThat(office.submissions(claim)).containsExactly("1 1 ACCEPTED_BY_PAYER", "2 1 SUBMITTED");
  }

  @Test
  void acceptAndRejectInOneAnswerCountAsRejected() {
    UUID claim = sent();

    office.tell(
        office.answer(
            office.newest(claim),
            Map.of("payerClaimNumber", "ZZPCN1"),
            ClaimOffice.status("ZZA2", "ZZS02", ""),
            ClaimOffice.status("ZZA3", "ZZS01", "IL")));

    assertThat(office.state(claim)).isEqualTo("REJECTED");
    assertThat(task(claim)).isEqualTo("ANSWER_CONFLICT");
    assertThat(office.view(claim).has("payerClaimNumber")).isFalse();
  }

  @Test
  void aCategoryNobodyKnowsChangesNothingAndAsksAPerson() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.queued(claim);

    office.tell(
        office.answer(office.newest(claim), Map.of(), ClaimOffice.status("ZZX9", "ZZX1", "")));

    assertThat(office.state(claim)).isEqualTo("QUEUED");
    assertThat(office.submissions(claim)).containsExactly("1 1 QUEUED");
    assertThat(task(claim)).isEqualTo("UNKNOWN_CATEGORY");
    assertThat(office.view(claim).path("taskReason").asString()).contains("ZZX9");
    assertThat(kinds(claim)).endsWith("ANSWER_NOTED");
  }

  @Test
  void aPendingClaimIsOnlyNoted() {
    UUID claim = sent();

    office.tell(
        office.answer(office.newest(claim), Map.of(), ClaimOffice.status("ZZP1", "ZZS02", "")));

    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
    assertThat(task(claim)).isEmpty();
    assertThat(kinds(claim)).endsWith("ANSWER_NOTED");
  }

  @Test
  void anAnswerToATryThatNeverLeftIsATask() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.tell("BatchAbandoned", office.queued(claim), Map.of());

    office.acceptedByPayer(office.newest(claim), "ZZPCN1");

    assertThat(task(claim)).isEqualTo("ARRIVED_LATE");
    assertThat(office.submissions(claim)).containsExactly("1 1 ABANDONED");
  }

  @ParameterizedTest
  @CsvSource({"correct, 7, CORRECTION_FAILED", "void, 8, VOID_FAILED"})
  void aRejectedCorrectionKeepsTheDecision(String what, String frequency, String task) {
    UUID claim = office.decided("ADJUDICATED_PAID");
    assertThat(office.again(claim, what, Map.of("reason", "Billed twice")).status()).isEqualTo(202);

    office.rejected(office.newest(claim));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
    assertThat(office.submissions(claim)).last().isEqualTo("2 " + frequency + " REJECTED");
    assertThat(task(claim)).isEqualTo(task);
    assertThat(rejected("")).containsExactly(claim.toString());
  }

  @ParameterizedTest
  @CsvSource({"ENVELOPE, 025, envelope of the file: 025", "SYNTAX, CLM @22:2 1, file: CLM @22:2 1"})
  void aFileThatCannotBeReadRejectsEachOfItsClaims(String stage, String issue, String words) {
    UUID[] all = {office.claim(line("ZZ101", 1)), office.claim(line("ZZ102", 1))};
    UUID batch = office.queued(all);
    office.tell("BatchSent", batch, Map.of());

    for (int time = 0; time < 2; time++) {
      office.tell(
          "BatchRejected", batch, Map.of("stage", stage, "code", "R", "issues", List.of(issue)));
    }

    assertThat(all).allSatisfy(one -> assertThat(office.state(one)).isEqualTo("REJECTED"));
    JsonNode reject = office.view(all[0]).path("head").path("reject");
    assertThat(reject.path("stage").asString()).isEqualTo(stage);
    assertThat(reject.path("reason").asString()).endsWith(words);
    assertThat(shownBatch(batch).path("rejected").asInt()).isEqualTo(2);
    assertThat(shownBatch(batch).has("readableAt")).isFalse();
  }

  @Test
  void aReadableFileIsMarkedOnce() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);

    office.tell("BatchAccepted", batch, Map.of());
    String first = shownBatch(batch).path("readableAt").asString();
    office.tell("BatchAccepted", batch, Map.of());
    office.tell("BatchSent", batch, Map.of());

    assertThat(first).isNotEmpty();
    assertThat(shownBatch(batch).path("readableAt").asString()).isEqualTo(first);
    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
  }

  @Test
  void aClaimThatTheFileLeftOutIsInTheListOfRejects() {
    UUID claim = office.claim(line("ZZ101", 1));

    office.omit(office.queued(claim), "patient.address.line1", "DELIMITER", claim);

    JsonNode reject = office.view(claim).path("head").path("reject");
    assertThat(reject.path("stage").asString()).isEqualTo("FILE");
    assertThat(reject.path("codes").path(0).asString())
        .isEqualTo("patient.address.line1:DELIMITER");
    assertThat(rejected("")).containsExactly(claim.toString());
  }

  @Test
  void twoAnswersAboutOneClaimInOneReadingBothCount() {
    UUID claim = sent();
    UUID last = office.newest(claim);

    office.tell(
        office.answer(last, Map.of(), ClaimOffice.status("ZZA2", "", "")),
        office.answer(
            last, Map.of("payerClaimNumber", "ZZPCN1"), ClaimOffice.status("ZZA2", "", "")));

    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(kinds(claim)).endsWith("ANSWER_ACCEPTED", "ANSWER_ACCEPTED");
  }

  @Test
  void aBatchThatIsMostlyRejectedIsCountedOnce() {
    office.queued(office.claim(line("ZZ101", 1)));
    UUID[] all = office.copies(20);
    office.tell("BatchSent", office.queued(all), Map.of());
    double before = metrics.counter("cb.claim.batches.rejected").count();

    Stream.of(all).limit(4).forEach(one -> office.rejected(office.newest(one)));
    assertThat(metrics.counter("cb.claim.batches.rejected").count()).isEqualTo(before);
    Stream.of(all).skip(4).limit(2).forEach(one -> office.rejected(office.newest(one)));

    assertThat(metrics.counter("cb.claim.batches.rejected").count()).isEqualTo(before + 1);
  }

  private UUID sent() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.tell("BatchSent", office.queued(claim), Map.of());
    return claim;
  }

  private double count(String stage) {
    return metrics.counter("cb.claims.rejected", "stage", stage).count();
  }

  private JsonNode shownBatch(UUID batch) {
    return office.biller.get(ClaimOffice.BATCHES + "/" + batch).body();
  }

  private String task(UUID claim) {
    return office.view(claim).path("head").path("task").asString("");
  }

  private List<String> rejected(String more) {
    return office
        .biller
        .get(ClaimOffice.CLAIMS + "?view=REJECTED&practiceId=" + office.clinic.practice + more)
        .body()
        .path("items")
        .findValuesAsString("id");
  }

  private List<String> kinds(UUID claim) {
    return office.rows(
        "select kind from claim_event where claim_id = '%s' order by id".formatted(claim));
  }
}
