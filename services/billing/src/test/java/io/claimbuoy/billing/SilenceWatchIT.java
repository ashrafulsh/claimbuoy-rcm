package io.claimbuoy.billing;

import static io.claimbuoy.billing.ClaimOffice.said;
import static io.claimbuoy.billing.ClaimOffice.status;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.SilenceStore;
import io.claimbuoy.billing.application.SilenceWatch;
import io.claimbuoy.billing.application.StatusDesk;
import io.claimbuoy.platform.messaging.EventReader;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class SilenceWatchIT {

  private static final Instant NOON = Instant.parse("2026-08-03T17:00:00Z");

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;
  @Autowired private SilenceStore store;
  @Autowired private StatusDesk desk;

  private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.listStatuses();
  }

  @ParameterizedTest
  @CsvSource({"23,''", "25,NO_FILE_ANSWER", "72,NO_FILE_ANSWER", "96,NO_CLAIM_ANSWER"})
  void aSilentClearinghouseIsATask(int hours, String task) {
    UUID claim = sentAtNoon();

    look(Duration.ofHours(hours));

    assertThat(task(claim)).isEqualTo(task);
    assertThat(metrics.get("cb.claims.silent").gauge().value()).isEqualTo(task.isEmpty() ? 0 : 1);
  }

  @Test
  void aFileThatWasReadIsOnlyLateAfterDays() {
    UUID claim = sentAtNoon();
    office.tell("BatchAccepted", batch(claim), Map.of());

    look(Duration.ofDays(3));
    assertThat(task(claim)).isEmpty();
    look(Duration.ofDays(4));
    assertThat(task(claim)).isEqualTo("NO_CLAIM_ANSWER");

    office.accepted(office.newest(claim));
    assertThat(task(claim)).isEmpty();
  }

  @Test
  void theAnswerOfTheFileEndsItsTask() {
    UUID claim = sentAtNoon();
    look(Duration.ofHours(25));

    office.tell("BatchAccepted", batch(claim), Map.of());

    assertThat(task(claim)).isEmpty();
  }

  @Test
  void aTaskThatWasClosedDoesNotComeBack() {
    UUID claim = sentAtNoon();
    look(Duration.ofHours(25));
    office.clinic.change("update claim set task = null, task_reason = null");

    look(Duration.ofHours(26));

    assertThat(task(claim)).isEmpty();
  }

  @Test
  void anotherTaskIsNotCoveredUp() {
    UUID claim = sentAtNoon();
    office.clinic.change("update claim set task = 'ARRIVED_LATE', task_reason = 'Twice'");

    look(Duration.ofDays(4));

    assertThat(task(claim)).isEqualTo("ARRIVED_LATE");
  }

  @Test
  void aPayerThatDoesNotDecideIsAskedOnce() {
    UUID claim = atPayerAtNoon();

    look(Duration.ofDays(21));
    assertThat(inquiries(claim)).isEmpty();
    look(Duration.ofDays(22));
    look(Duration.ofDays(22).plusHours(1));
    assertThat(inquiries(claim)).containsExactly("QUEUED WATCH");
    assertThat(office.rows("select type from outbox where destination = 'cb.edi.inquiry'"))
        .containsExactly("CheckClaimStatus");

    office.tell(office.reported(inquiry(claim), said(Map.of(), status("ZZP1", "ZZS02", ""))));
    look(Duration.ofDays(30));
    assertThat(inquiries(claim)).containsExactly("IN_PROCESS WATCH");
    look(Duration.ofDays(44));
    assertThat(inquiries(claim)).containsExactly("IN_PROCESS WATCH", "QUEUED WATCH");
  }

  @Test
  void theDaysOfThePayerCount() {
    office.clinic.change(
        "update payer_rule set file_answer_hours = 48, claim_answer_days = 10, decision_days = 2");
    UUID silent = sentAtNoon();
    look(Duration.ofHours(47));
    assertThat(task(silent)).isEmpty();
    look(Duration.ofDays(10));
    assertThat(task(silent)).isEqualTo("NO_FILE_ANSWER");

    office.acceptedByPayer(office.newest(silent), "ZZPCN1");
    office.clinic.change("update claim set state_at = '%s'".formatted(NOON));
    look(Duration.ofDays(3));
    assertThat(inquiries(silent)).containsExactly("QUEUED WATCH");
  }

  @Test
  void aDecisionWithoutARemittanceIsATaskAfterTenDays() {
    UUID claim = atPayerAtNoon();
    look(Duration.ofDays(22));
    office.tell(
        office.reported(
            inquiry(claim), said(Map.of("paidCents", 9_000), status("ZZF1", "ZZS02", ""))));
    office.clinic.change("update status_inquiry set answered_at = '%s'".formatted(NOON));

    look(Duration.ofDays(10));
    assertThat(task(claim)).isEmpty();
    look(Duration.ofDays(11));
    assertThat(task(claim)).isEqualTo("REMITTANCE_MISSING");
  }

  @Test
  void aClaimThatThePayerKnowsIsNotSilent() {
    UUID claim = sentAtNoon();
    StubExchange.LOCAL.of(claim.toString()).status = 503;
    office.tell(
        office.reported(office.ask(claim).id(), said(Map.of(), status("ZZP1", "ZZS02", ""))));

    look(Duration.ofDays(4));

    assertThat(task(claim)).isEmpty();
  }

  private UUID sentAtNoon() {
    UUID claim = office.sent();
    office.clinic.change("update claim_batch set sent_at = '%s'".formatted(NOON));
    office.clinic.change("update claim set state_at = '%s'".formatted(NOON));
    return claim;
  }

  private UUID atPayerAtNoon() {
    UUID claim = office.atPayer();
    office.clinic.change("update claim set state_at = '%s'".formatted(NOON));
    return claim;
  }

  private void look(Duration later) {
    Clock clock = Clock.fixed(NOON.plus(later), ZoneOffset.UTC);
    office.clinic.office.inside(
        () -> {
          new SilenceWatch(store, desk, metrics, clock).look();
          return null;
        });
  }

  private String task(UUID claim) {
    return office.view(claim).path("head").path("task").asString("");
  }

  private UUID batch(UUID claim) {
    return office.scrub.ask(
        "select batch_id from claim_submission where claim_id = '" + claim + "'", UUID.class);
  }

  private UUID inquiry(UUID claim) {
    return office.scrub.ask(
        "select id from status_inquiry where claim_id = '" + claim + "'", UUID.class);
  }

  private List<String> inquiries(UUID claim) {
    return office.rows(
        "select state || ' ' || source from status_inquiry where claim_id = '%s' order by requested_at"
            .formatted(claim));
  }
}
