package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.Submissions;
import io.claimbuoy.platform.messaging.EventReader;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class BatchEventIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private Submissions submissions;
  @Autowired private MeterRegistry metrics;
  @Autowired private List<EventReader> readers;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
  }

  @Test
  void sentTwiceIsSubmittedOnce() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);

    office.tell("BatchSent", batch, Map.of());
    office.tell("BatchSent", batch, Map.of());

    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
    assertThat(office.submissions(claim)).containsExactly("1 1 SUBMITTED");
    assertThat(office.batch(batch)).isEqualTo("SENT 1 0 1 0");
    assertThat(office.events(claim))
        .containsExactly(
            "ClaimCreated",
            "ClaimStateChanged READY",
            "ClaimStateChanged QUEUED",
            "ClaimStateChanged SUBMITTED",
            "ClaimSubmitted");
  }

  @Test
  void theAgeOfTheQueueIsMeasured() {
    UUID batch = office.queued(office.claim(line("ZZ101", 1)));
    office.clinic.change(
        "update claim_batch set created_at = now() - interval '20 minutes' where id = '"
            + batch
            + "'");

    assertThat(queueAge()).isGreaterThanOrEqualTo(1200);

    office.tell("BatchSent", batch, Map.of());
    assertThat(queueAge()).isLessThan(1200);
  }

  private double queueAge() {
    office.clinic.office.inside(
        () -> {
          submissions.measure();
          return null;
        });
    return metrics.get("cb.claim.queue.oldest.seconds").gauge().value();
  }

  @Test
  void aHeldBatchKeepsItsClaims() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);

    office.tell("BatchHeld", batch, Map.of("state", "UNKNOWN"));
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
    office.tell("BatchHeld", batch, Map.of("state", "REFUSED", "code", "UNAUTHORIZED"));
    office.tell("BatchHeld", batch, Map.of("state", "REFUSED", "code", "UNAUTHORIZED"));

    assertThat(office.batch(batch)).isEqualTo("REFUSED 1 1 0 0");
    assertThat(office.state(claim)).isEqualTo("QUEUED");
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
    office.tell("BatchSent", batch, Map.of());
    office.tell("BatchHeld", batch, Map.of("state", "UNKNOWN"));
    assertThat(office.batch(batch)).isEqualTo("SENT 1 0 1 0");
  }

  @Test
  void anAbandonedBatchGivesItsClaimsBackOnce() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);

    office.tell("BatchAbandoned", batch, Map.of());
    assertThat(office.state(claim)).isEqualTo("READY");
    UUID next = office.queued(claim);
    office.tell("BatchAbandoned", batch, Map.of());
    office.tell("BatchSent", batch, Map.of());

    assertThat(office.state(claim)).isEqualTo("QUEUED");
    assertThat(office.submissions(claim)).containsExactly("1 1 ABANDONED", "2 1 QUEUED");
    assertThat(office.batch(next)).isEqualTo("QUEUED 1 1 0 0");
  }

  @Test
  void aFileThatArrivedAfterAllIsATaskForAPerson() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);
    office.tell("BatchAbandoned", batch, Map.of());
    office.tell("BatchSent", office.queued(claim), Map.of());

    office.tell("BatchArrivedLate", batch, Map.of());
    office.tell("BatchArrivedLate", batch, Map.of());

    JsonNode shown = office.view(claim);
    assertThat(shown.path("head").path("state").asString()).isEqualTo("SUBMITTED");
    assertThat(shown.path("head").path("task").asString()).isEqualTo("ARRIVED_LATE");
    assertThat(shown.path("taskReason").asString()).contains("may be there twice");
    assertThat(
            office.rows(
                "select kind from claim_event where kind = 'ARRIVED_LATE' and claim_id = '%s'"
                    .formatted(claim)))
        .hasSize(1);
    assertThat(close(claim).status()).isEqualTo(204);
  }

  @Test
  void anAbandonedClaimWithANewFaultIsNotReady() {
    office.clinic.approved(1);
    UUID claim = office.claim(line("ZZ301", 1));
    UUID batch = office.queued(claim);
    office.clinic.change("update prior_auth set state = 'CANCELLED'");
    office.scrub.checked(visit(claim));
    assertThat(ScrubOffice.codes(office.scrub.latest(visit(claim)))).contains("AUTH-001");
    assertThat(office.state(claim)).isEqualTo("QUEUED");

    office.tell("BatchAbandoned", batch, Map.of());

    assertThat(office.state(claim)).isEqualTo("SCRUB_FAILED");
  }

  @Test
  void aClaimTheFileCannotCarryIsNamedAndTheRestGoes() {
    UUID bad = office.claim(line("ZZ101", 1));
    UUID good = office.claim(line("ZZ102", 1));
    UUID batch = office.queued(bad, good);

    office.omit(batch, "patient.address.line1", "DELIMITER", bad);
    office.omit(batch, "patient.address.line1", "DELIMITER", bad);
    office.tell("BatchSent", batch, Map.of());

    assertThat(office.state(bad)).isEqualTo("SCRUB_FAILED");
    assertThat(office.state(good)).isEqualTo("SUBMITTED");
    assertThat(office.batch(batch)).isEqualTo("SENT 2 0 1 1");
    JsonNode run = office.scrub.latest(visit(bad));
    assertThat(ScrubOffice.codes(run)).containsExactly("EDI-001");
    JsonNode finding = run.path("findings").path(0);
    assertThat(finding.path("message").asString()).contains("patient.address.line1", "* : ^ ~");
    assertThat(finding.path("target").asString()).isEqualTo("PATIENT");
    Answer refused = office.scrub.override(office.scrub.manager, finding, "Never mind");
    assertThat(refused.status()).as("%s", refused.body()).isEqualTo(409);
    assertThat(office.state(bad)).isEqualTo("SCRUB_FAILED");
    assertThat(
            office
                .biller
                .send("POST", ClaimOffice.CLAIMS + "/" + bad + "/scrub", "")
                .body()
                .path("head")
                .path("state")
                .asString())
        .isEqualTo("READY");
  }

  @Test
  void whenEverythingIsLeftOutTheBatchEnds() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);

    office.omit(batch, "lines[0].code", "TOO_LONG", claim);

    assertThat(office.batch(batch)).isEqualTo("ABANDONED 1 0 0 1");
    assertThat(office.scrub.latest(visit(claim)).path("findings").path(0).path("lineNo").asInt())
        .isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({
    "NOTHING_PASSED_ON, VOIDED",
    "PRIMARY_UNPOSTED, VOIDED",
    "PRIOR_RESULT_CHANGED, DRAFT"
  })
  void threeCodesMakeNoFinding(String code, String state) {
    UUID claim = office.claim(line("ZZ101", 1));

    office.omit(office.queued(claim), "payment", code, claim);

    assertThat(office.state(claim)).isEqualTo(state);
    assertThat(ScrubOffice.codes(office.scrub.latest(visit(claim)))).isEmpty();
  }

  @Test
  void omittedVoidKeepsDecision() {
    UUID claim = office.decided("ADJUDICATED_PAID");
    UUID batch = again(claim, "void");

    office.omit(batch, "patient.address.line1", "DELIMITER", claim);

    JsonNode shown = office.view(claim);
    assertThat(shown.path("head").path("state").asString()).isEqualTo("ADJUDICATED_PAID");
    assertThat(shown.path("head").path("task").asString()).isEqualTo("VOID_FAILED");
    assertThat(shown.path("taskReason").asString()).contains("patient.address.line1");
    assertThat(ScrubOffice.codes(office.scrub.latest(visit(claim)))).containsExactly("EDI-001");
    assertThat(office.biller.post(ClaimOffice.BATCHES, office.allReady()).problem())
        .isEqualTo("nothing-ready");
  }

  @Test
  void anAbandonedCorrectionKeepsDecisionAndItsTaskCanBeClosed() {
    UUID claim = office.decided("ADJUDICATED_PARTIAL");
    office.tell("BatchAbandoned", again(claim, "correct"), Map.of());
    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PARTIAL");
    assertThat(office.view(claim).path("head").path("task").asString())
        .isEqualTo("CORRECTION_FAILED");

    assertThat(close(claim).status()).isEqualTo(204);

    assertThat(office.view(claim).path("head").has("task")).isFalse();
    assertThat(office.view(claim).path("events").findValuesAsString("reason"))
        .endsWith("Called the payer");
    assertThat(close(claim).problem()).isEqualTo("no-task");
    again(claim, "correct");
    assertThat(office.submissions(claim))
        .containsExactly("1 1 ACCEPTED", "2 7 ABANDONED", "3 7 QUEUED");
  }

  @Test
  void aCorrectedClaimIsNeverSentAsANewOne() {
    UUID claim = office.decided("ADJUDICATED_PAID");
    office.tell("BatchAbandoned", again(claim, "correct"), Map.of());

    office.biller.send("POST", ClaimOffice.CLAIMS + "/" + claim + "/scrub", "");

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
  }

  private Answer close(UUID claim) {
    String address = ClaimOffice.CLAIMS + "/" + claim;
    return office.biller.send(
        "POST",
        address + "/task/close",
        Map.of("note", "Called the payer"),
        "If-Match",
        office.biller.get(address).tag());
  }

  private UUID again(UUID claim, String what) {
    Answer asked = office.again(claim, what, Map.of("reason", "Billed twice"));
    assertThat(asked.status()).as("%s", asked.body()).isEqualTo(202);
    return asked.id();
  }

  private UUID visit(UUID claim) {
    return office.scrub.ask(
        "select encounter_id from claim where id = '" + claim + "'", UUID.class);
  }
}
