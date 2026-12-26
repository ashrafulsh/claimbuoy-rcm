package io.claimbuoy.billing;

import static io.claimbuoy.billing.ClaimOffice.said;
import static io.claimbuoy.billing.ClaimOffice.status;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.ClaimStatuses;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
class ClaimStatusIT {

  private static final Map<String, Object> PENDING =
      said(Map.of("payerClaimNumber", "ZZPCN9"), status("ZZP1", "ZZS02", ""));

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;
  @Autowired private ClaimStatuses statuses;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.listStatuses();
  }

  @Test
  void aPendingAnswerIsShownAtOnceAndWrittenByTheEvent() {
    UUID claim = office.sent();

    Answer shown = says(claim, PENDING);

    assertThat(shown.status()).as("%s", shown.body()).isEqualTo(200);
    assertThat(shown.body().path("state").asString()).isEqualTo("IN_PROCESS");
    assertThat(shown.body().path("reason").asString())
        .isEqualTo("Demo pending (ZZP1): Demo waits for review (ZZS02)");
    assertThat(shown.body().has("paidCents")).isFalse();
    assertThat(newest(claim).path("state").asString()).isEqualTo("REQUESTED");

    office.tell(office.reported(shown.id(), PENDING));

    JsonNode kept = newest(claim);
    assertThat(kept.path("state").asString()).isEqualTo("IN_PROCESS");
    assertThat(kept.path("reason").asString()).isEqualTo(shown.body().path("reason").asString());
    assertThat(kept.has("answeredAt")).isTrue();
    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
    assertThat(office.view(claim).path("payerClaimNumber").asString()).isEqualTo("ZZPCN9");
    assertThat(office.view(claim).path("events").findValuesAsString("kind"))
        .endsWith("STATUS_REPORTED");
  }

  @Test
  void aFinalAnswerShowsTheMoneyAndMovesNone() {
    UUID claim = office.atPayer();
    List<String> before = office.events(claim);
    Map<String, Object> paid =
        said(Map.of("paidCents", 9_000, "date", "2026-08-01"), status("ZZF1", "ZZS02", ""));

    Answer shown = says(claim, paid);
    office.tell(office.reported(shown.id(), paid));

    assertThat(shown.body().path("state").asString()).isEqualTo("FINALIZED");
    assertThat(shown.body().path("paidCents").asLong()).isEqualTo(9_000);
    assertThat(newest(claim).path("paidCents").asLong()).isEqualTo(9_000);
    assertThat(newest(claim).path("reportedOn").asString()).isEqualTo("2026-08-01");
    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(office.view(claim).path("payerClaimNumber").asString()).isEqualTo("ZZPCN1");
    assertThat(office.events(claim)).isEqualTo(before);
  }

  @Test
  void aClaimThatThePayerDoesNotHaveIsATask() {
    UUID claim = office.sent();
    Map<String, Object> unknown = said(Map.of(), status("ZZA3", "ZZS01", "IL"));

    Answer shown = says(claim, unknown);
    office.tell(office.reported(shown.id(), unknown));

    assertThat(shown.body().path("state").asString()).isEqualTo("NOT_FOUND");
    assertThat(office.state(claim)).isEqualTo("SUBMITTED");
    assertThat(task(claim)).isEqualTo("NOT_FOUND_AT_PAYER");

    office.accepted(office.newest(claim));
    assertThat(task(claim)).isEmpty();
  }

  @Test
  void anUnknownGroupIsATaskAndSaysNothing() {
    UUID claim = office.sent();
    Map<String, Object> strange = said(Map.of("paidCents", 5), status("ZZX9", "ZZS01", ""));

    Answer shown = says(claim, strange);
    office.tell(office.reported(shown.id(), strange));

    assertThat(shown.body().path("state").asString()).isEqualTo("UNCLEAR");
    assertThat(shown.body().has("paidCents")).isFalse();
    assertThat(task(claim)).isEqualTo("UNKNOWN_CATEGORY");
  }

  @Test
  void aSilentPayerIsAskedAgainFromTheQueue() {
    UUID claim = office.sent();
    StubExchange.LOCAL.of(claim.toString()).status = 503;

    Answer asked = office.ask(claim);
    Answer repeated = office.ask(claim);

    assertThat(asked.status()).isEqualTo(202);
    assertThat(asked.body().path("state").asString()).isEqualTo("QUEUED");
    assertThat(repeated.status()).isEqualTo(202);
    assertThat(repeated.id()).isEqualTo(asked.id());
    assertThat(StubExchange.LOCAL.of(claim.toString()).asked).hasSize(1);
    assertThat(jobs()).hasSize(1);

    office.clinic.change("update status_inquiry set queued_at = queued_at - interval '61 minutes'");
    followUp();
    assertThat(jobs()).hasSize(2);

    office.clinic.change(
        "update status_inquiry set requested_at = requested_at - interval '7 hours'");
    followUp();
    assertThat(newest(claim).path("state").asString()).isEqualTo("FAILED");
    assertThat(newest(claim).path("trouble").asString()).isEqualTo("NO_ANSWER");

    office.tell(office.reported(asked.id(), PENDING));
    assertThat(newest(claim).path("state").asString()).isEqualTo("IN_PROCESS");
    assertThat(newest(claim).has("trouble")).isFalse();
  }

  @Test
  void theExchangeReadsWhatWasSent() {
    UUID claim = office.atPayer();
    Answer shown = says(claim, PENDING);

    JsonNode wish = StubExchange.LOCAL.of(claim.toString()).asked.getFirst();
    JsonNode question = question(shown.id()).body();

    assertThat(wish.path("inquiryId").asString()).isEqualTo(shown.id().toString());
    assertThat(question.path("trace")).isEqualTo(wish.path("trace"));
    assertThat(question.path("patientControlNumber").asString())
        .isEqualTo(office.view(claim).path("submissions").path(0).path("controlNumber").asString());
    assertThat(question.path("payerClaimNumber").asString()).isEqualTo("ZZPCN1");
    assertThat(question.path("payerCode").asString()).isEqualTo("ZZPAY03");
    assertThat(question.path("chargeCents").asLong()).isEqualTo(15_000);
    assertThat(question.path("firstDay")).isEqualTo(question.path("lastDay"));
    assertThat(question.path("subscriber").path("lastName").asString()).isNotEmpty();
    assertThat(question(UUID.randomUUID()).status()).isEqualTo(404);
  }

  @Test
  void onlyAClaimThatLeftCanBeAskedAbout() {
    UUID rejected = office.sent();
    office.rejected(office.newest(rejected));
    assertThat(office.ask(rejected).problem()).isEqualTo("not-at-payer");

    UUID ready = office.claim(ScrubOffice.line("ZZ101", 1));
    assertThat(office.ask(ready).problem()).isEqualTo("not-at-payer");
    assertThat(office.ask(UUID.randomUUID()).status()).isEqualTo(404);
  }

  @Test
  void anAnswerAboutAnEarlierTryIsNoTask() {
    UUID claim = office.sent();
    Map<String, Object> unknown = said(Map.of(), status("ZZA3", "ZZS01", "IL"));
    UUID old = says(claim, unknown).id();
    office.rejected(office.newest(claim));
    office.biller.send("POST", ClaimOffice.CLAIMS + "/" + claim + "/scrub", "");
    office.tell("BatchSent", office.queued(claim), Map.of());

    office.tell(office.reported(old, unknown));

    assertThat(task(claim)).isEmpty();
    assertThat(newest(claim).path("state").asString()).isEqualTo("NOT_FOUND");
  }

  private Answer says(UUID claim, Map<String, Object> findings) {
    StubExchange.LOCAL.of(claim.toString()).says = findings;
    return office.ask(claim);
  }

  private JsonNode newest(UUID claim) {
    Answer all = office.biller.get(ClaimOffice.CLAIMS + "/" + claim + "/answers");
    assertThat(all.status()).as("%s", all.body()).isEqualTo(200);
    return all.body().path("items").path(0);
  }

  private String task(UUID claim) {
    return office.view(claim).path("head").path("task").asString("");
  }

  private Answer question(UUID inquiry) {
    return new Api(port, SignedTokens.LOCAL.service("edi"))
        .send(
            "GET",
            "/internal/v1/status-inquiries/" + inquiry + "/question",
            "",
            "X-CB-Tenant",
            office.clinic.office.tenant.toString());
  }

  private List<String> jobs() {
    List<String> jobs =
        office.rows(
            "select payload::text from outbox where destination = 'cb.edi.inquiry' order by seq");
    assertThat(jobs)
        .allSatisfy(one -> assertThat(EventContract.faults("cb.edi.inquiry", one)).isEmpty());
    return jobs;
  }

  private void followUp() {
    office.clinic.office.inside(
        () -> {
          statuses.followUp();
          return null;
        });
  }
}
