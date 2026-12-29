package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class ClaimMoneyIT {

  private record Paid(long allowed, long denied) {}

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;
  @Autowired private RoundTrips trips;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
    office.listStatuses();
  }

  private Event posted(UUID claim, long openCents, Paid... lines) {
    return told(claim, openCents, Map.of(), lines);
  }

  private Event takenBack(UUID claim, long openCents, boolean undecides, Paid... lines) {
    return told(claim, openCents, Map.of("kind", "REVERSAL", "undecides", undecides), lines);
  }

  private Event unposted(UUID claim, long openCents, boolean undecides, Integer... lineNumbers) {
    return event(
        "ClaimUnposted",
        claim,
        Map.of(
            "postingId",
            UUID.randomUUID(),
            "claimId",
            claim,
            "practiceId",
            office.clinic.practice,
            "payerId",
            UUID.randomUUID(),
            "remittanceId",
            UUID.randomUUID(),
            "undecides",
            undecides,
            "openCents",
            openCents,
            "claimLineIds",
            Stream.of(lineNumbers).map(number -> lineIds(claim).get(number - 1)).toList()));
  }

  private List<String> lineIds(UUID claim) {
    return office.rows(
        "select id::text from claim_line where claim_id = '%s' order by line_no".formatted(claim));
  }

  private Event told(UUID claim, long openCents, Map<String, Object> kind, Paid... lines) {
    List<String> ids = lineIds(claim);
    List<Map<String, Object>> decided =
        IntStream.range(0, lines.length)
            .filter(at -> lines[at] != null)
            .mapToObj(at -> decided(ids.get(at), lines[at]))
            .toList();
    Map<String, Object> payload =
        new HashMap<>(
            Map.ofEntries(
                Map.entry("postingId", UUID.randomUUID()),
                Map.entry("claimId", claim),
                Map.entry("practiceId", office.clinic.practice),
                Map.entry("payerId", UUID.randomUUID()),
                Map.entry("remittanceId", UUID.randomUUID()),
                Map.entry("status", "1"),
                Map.entry("payerClaimNumber", "ZZICN1"),
                Map.entry("paymentDate", "2026-12-23"),
                Map.entry("openCents", openCents),
                Map.entry("adjustments", List.of()),
                Map.entry("lines", decided)));
    payload.putAll(kind);
    return event("ClaimPosted", claim, payload);
  }

  private Event event(String type, UUID claim, Map<String, Object> payload) {
    return new Event(
        UUID.randomUUID(),
        type,
        1,
        Instant.now(),
        office.clinic.office.tenant,
        office.clinic.practice,
        claim,
        "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01",
        JsonMapper.shared().valueToTree(payload));
  }

  private static Map<String, Object> decided(String line, Paid paid) {
    return Map.of(
        "claimLineId",
        line,
        "chargeLineId",
        UUID.randomUUID(),
        "paidCents",
        paid.allowed(),
        "allowedCents",
        paid.allowed(),
        "contractCents",
        0,
        "governmentCents",
        0,
        "patientCents",
        0,
        "deniedCents",
        paid.denied(),
        "deniedCodes",
        paid.denied() == 0 ? List.of() : List.of("CO ZZ010"),
        "adjustments",
        List.of());
  }

  private void tell(Event... events) {
    assertThat(events)
        .allSatisfy(
            event ->
                assertThat(
                        EventContract.faults(
                            "cb.ledger.money.v1", JsonMapper.shared().writeValueAsString(event)))
                    .isEmpty());
    EventReader money =
        readers.stream().filter(one -> one.name().equals("claim-money")).findFirst().orElseThrow();
    office.clinic.office.inside(
        () -> {
          money.apply(List.of(events));
          return null;
        });
  }

  private List<String> steps(UUID claim) {
    return office.rows(
        "select kind || ' ' || to_state from claim_event where claim_id = '%s' and kind in"
                .formatted(claim)
            + " ('PAYER_HAS_IT', 'DECIDED', 'NOTHING_OPEN') order by id");
  }

  private List<String> history(UUID claim) {
    return office.rows(
        "select concat_ws(' ', kind, to_state) from claim_event where claim_id = '%s' order by id"
            .formatted(claim));
  }

  private List<String> figures(UUID claim) {
    return office.rows(
        "select concat_ws(' ', paid_cents, allowed_cents, patient_cents, denied_cents, denied_codes::text, decided_on) from claim_line where claim_id = '%s'"
            .formatted(claim));
  }

  private UUID twoLines() {
    UUID claim = office.claim(line("ZZ101", 1), line("ZZ102", 1));
    office.tell("BatchSent", office.queued(claim), Map.of());
    return claim;
  }

  @Test
  void aPaidClaimIsPaidAndClosed() {
    UUID claim = office.atPayer();

    tell(posted(claim, 0, new Paid(10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("CLOSED");
    assertThat(steps(claim)).containsExactly("DECIDED ADJUDICATED_PAID", "NOTHING_OPEN CLOSED");
    assertThat(office.events(claim))
        .endsWith("ClaimStateChanged ADJUDICATED_PAID", "ClaimStateChanged CLOSED");
    assertThat(figures(claim)).containsExactly("10000 10000 0 0 {} 2026-12-23");
    assertThat(
            office.rows(
                "select pccn || ' ' || adjudicated_on from claim where id = '%s'".formatted(claim)))
        .containsExactly("ZZICN1 2026-12-23");
    assertThat(
            office.rows(
                "select distinct state from deadline where claim_id = '%s'".formatted(claim)))
        .containsExactly("MET");
  }

  @Test
  void aDeniedClaimStaysOpen() {
    UUID claim = office.sent();

    tell(posted(claim, 15_000, new Paid(0, 15_000)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_DENIED");
  }

  @Test
  void aClaimSplitInTwoIsPartialAndThenPaid() {
    UUID claim = twoLines();

    tell(posted(claim, 9_000, new Paid(10_000, 0)));
    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PARTIAL");

    tell(posted(claim, 100, null, new Paid(6_000, 0)));
    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
  }

  @Test
  void twoPartsInOneBatchCountTogether() {
    UUID claim = twoLines();

    tell(posted(claim, 9_000, new Paid(10_000, 0)), posted(claim, 0, null, new Paid(6_000, 0)));

    assertThat(steps(claim)).containsExactly("DECIDED ADJUDICATED_PAID", "NOTHING_OPEN CLOSED");
  }

  @Test
  void aReversalOpensTheLinesAgain() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(takenBack(claim, 15_000, true, new Paid(-10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PARTIAL");
    assertThat(figures(claim)).containsExactly("");
  }

  @Test
  void aReversalNeverClosesAClaim() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(takenBack(claim, 0, true, new Paid(-10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PARTIAL");
  }

  @Test
  void aReversalAndItsCorrectionInOneBatchLeaveTheCorrection() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(
        takenBack(claim, 15_000, true, new Paid(-10_000, 0)),
        told(claim, 100, Map.of("kind", "CORRECTION"), new Paid(8_000, 0)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
    assertThat(figures(claim)).containsExactly("8000 8000 0 0 {} 2026-12-23");
  }

  @Test
  void theReversalOfASecondPaymentLeavesTheFirstDecision() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(takenBack(claim, 0, false, new Paid(-10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("CLOSED");
    assertThat(figures(claim)).containsExactly("10000 10000 0 0 {} 2026-12-23");
  }

  @Test
  void anUnpostedClaimWaitsForThePayerAgain() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));
    assertThat(office.state(claim)).isEqualTo("CLOSED");

    tell(unposted(claim, 15_000, true, 1));

    assertThat(office.state(claim)).isEqualTo("ACCEPTED_BY_PAYER");
    assertThat(figures(claim)).containsExactly("");
    assertThat(
            office.rows(
                "select (adjudicated_on is null)::text from claim where id = '%s'"
                    .formatted(claim)))
        .containsExactly("true");

    tell(posted(claim, 0, new Paid(10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("CLOSED");
  }

  @Test
  void unpostingOneOfTwoPartsLeavesTheOther() {
    UUID claim = twoLines();
    tell(posted(claim, 9_000, new Paid(10_000, 0)), posted(claim, 0, null, new Paid(6_000, 0)));

    tell(unposted(claim, 6_000, true, 2));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PARTIAL");
  }

  @Test
  void unpostingASecondPaymentLeavesTheFirstDecision() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(unposted(claim, 0, false));

    assertThat(office.state(claim)).isEqualTo("CLOSED");
    assertThat(figures(claim)).containsExactly("10000 10000 0 0 {} 2026-12-23");
  }

  @Test
  void takingASecondPaymentAwayIsNoStepOfTheClaim() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));
    List<String> before = history(claim);

    tell(unposted(claim, 0, false));
    tell(takenBack(claim, 0, false, new Paid(-10_000, 0)));

    assertThat(history(claim)).containsExactlyElementsOf(before);
  }

  @Test
  void aClosedClaimWithSomethingOpenAgainIsOpened() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(unposted(claim, 5_000, false));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
  }

  @ParameterizedTest
  @ValueSource(strings = {"READY", "SUBMITTED"})
  void aClaimThatIsWorkedOnAgainIsNotPulledBack(String state) {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));
    office.decide(claim, state, null);

    tell(unposted(claim, 15_000, true, 1));
    tell(unposted(claim, 15_000, false));

    assertThat(office.state(claim)).isEqualTo(state);
  }

  @Test
  void unpostedAndPostedRightInOneBatchLeavesTheRightOne() {
    UUID claim = office.sent();
    tell(posted(claim, 0, new Paid(10_000, 0)));

    tell(unposted(claim, 15_000, true, 1), posted(claim, 100, new Paid(8_000, 0)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
    assertThat(figures(claim)).containsExactly("8000 8000 0 0 {} 2026-12-23");
  }

  @ParameterizedTest
  @ValueSource(strings = {"REJECTED", "READY", "SCRUB_FAILED"})
  void aPaymentCountsWhateverTheDeskThinks(String state) {
    UUID claim = office.sent();
    office.decide(claim, state, null);

    tell(posted(claim, 100, new Paid(10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("ADJUDICATED_PAID");
  }

  @Test
  void aVoidedClaimStaysVoided() {
    UUID claim = office.sent();
    office.decide(claim, "VOIDED", null);

    tell(posted(claim, 0, new Paid(10_000, 0)));

    assertThat(office.state(claim)).isEqualTo("VOIDED");
  }

  @Test
  void aRemittanceEndsTheWaitForIt() {
    UUID claim = office.sent();
    office.clinic.change(
        "update claim set task = 'REMITTANCE_MISSING', task_reason = 'Ask' where id = '%s'"
            .formatted(claim));

    tell(posted(claim, 0, new Paid(10_000, 0)));

    assertThat(
            office.rows("select (task is null)::text from claim where id = '%s'".formatted(claim)))
        .containsExactly("true");
  }

  @Test
  void manyClaimsAreKeptWithAsManyStatementsAsOne() {
    int one = keeping(1);
    int many = keeping(50);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
  }

  private int keeping(int claims) {
    office.claim(line("ZZ101", 1));
    UUID[] all = office.copies(claims);
    office.tell("BatchSent", office.queued(all), Map.of());
    Event[] events =
        Stream.of(all).map(claim -> posted(claim, 0, new Paid(10_000, 0))).toArray(Event[]::new);
    int count = trips.during(() -> tell(events));
    assertThat(office.state(all[claims - 1])).isEqualTo("CLOSED");
    return count;
  }
}
