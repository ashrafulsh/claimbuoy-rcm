package io.claimbuoy.billing;

import static io.claimbuoy.billing.ClaimOffice.CLAIMS;
import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.Claims;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
class ClaimIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private Claims claims;
  @Autowired private List<EventReader> readers;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
  }

  @Test
  void aFinalVisitBecomesAClaimWithLinesPricesAndADeadline() {
    UUID claim = office.claim(line("ZZ101", 1), line("ZZ102", 2));

    JsonNode shown = office.view(claim);

    assertThat(shown.path("head").path("state").asString()).isEqualTo("READY");
    assertThat(shown.path("head").path("chargeCents").asLong()).isEqualTo(30_000);
    assertThat(shown.path("head").path("lastName").asString()).isEqualTo("Testerson");
    assertThat(shown.path("cleanFirstPass").asBoolean()).isTrue();
    assertThat(shown.path("lines").findValuesAsString("code")).containsExactly("ZZ101", "ZZ102");
    assertThat(shown.path("lines").path(1).path("units").asInt()).isEqualTo(2);
    assertThat(shown.path("lines").path(0).path("price").path("reason").asString())
        .isEqualTo("NO_CONTRACT");
    JsonNode deadline = shown.path("deadlines").path(0);
    assertThat(deadline.path("kind").asString()).isEqualTo("FILING_ORIGINAL");
    assertThat(deadline.path("dueOn").asString())
        .isEqualTo(office.clinic.today.plusDays(90).toString());
    assertThat(shown.path("events").findValuesAsString("kind")).containsExactly("BUILT", "CHECKED");
    assertThat(shown.path("changedSince").asBoolean()).isFalse();
    assertThat(office.events(claim)).containsExactly("ClaimCreated", "ClaimStateChanged READY");
  }

  @Test
  void aPersonWhoPaysAloneHasNoClaim() {
    office.clinic.change("update coverage set effective = daterange(current_date + 5, null)");

    office.scrub.finished(line("ZZ101", 1));

    assertThat(office.clinic.office.count("claim")).isZero();
  }

  @Test
  void aFaultStopsTheClaimUntilItIsRepaired() {
    UUID claim = office.claim(line("ZZ301", 1));
    assertThat(office.state(claim)).isEqualTo("SCRUB_FAILED");
    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
    office.clinic.approved(1);

    Answer checked = office.biller.send("POST", CLAIMS + "/" + claim + "/scrub", "");

    assertThat(checked.status()).as("%s", checked.body()).isEqualTo(200);
    assertThat(checked.body().path("head").path("state").asString()).isEqualTo("READY");
    assertThat(checked.body().path("cleanFirstPass").asBoolean()).isFalse();
  }

  @Test
  void anOverrideMakesTheClaimReady() {
    UUID visit = office.scrub.finished(line("ZZ301", 1));

    Answer done =
        office.scrub.override(
            office.scrub.manager,
            office.scrub.latest(visit).path("findings").path(0),
            "The payer said so");

    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    assertThat(office.state(office.of(visit))).isEqualTo("READY");
  }

  @Test
  void aVisitTakenBackTakesItsClaimAlong() {
    UUID visit = office.scrub.finished(line("ZZ101", 1));
    UUID claim = office.of(visit);

    assertThat(takeBack(visit).status()).isEqualTo(200);

    assertThat(office.state(claim)).isEqualTo("VOIDED");
    assertThat(office.view(claim).path("deadlines").path(0).path("state").asString())
        .isEqualTo("CANCELLED");
    assertThat(office.events(claim)).endsWith("ClaimStateChanged VOIDED");
    assertThatThrownBy(() -> office.clinic.change("update claim set state = 'READY'"))
        .hasMessageContaining("keeps its visit");
  }

  @Test
  void aVisitWhoseClaimIsOutStays() {
    UUID visit = office.scrub.finished(line("ZZ101", 1));
    office.queued(office.of(visit));

    Answer refused = takeBack(visit);

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("claim-out");
    assertThat(office.state(office.of(visit))).isEqualTo("QUEUED");
  }

  private Answer takeBack(UUID visit) {
    String address = ScrubOffice.VISITS + "/" + visit;
    Api coder = office.scrub.coder;
    return coder.send(
        "POST",
        address + "/void",
        Map.of("reason", "Wrong patient"),
        "If-Match",
        coder.get(address).tag());
  }

  @Test
  void theViewsShowWhatTheySay() {
    UUID ready = office.claim(line("ZZ101", 1));
    UUID broken = office.claim(line("ZZ301", 1));
    UUID out = office.claim(line("ZZ102", 1));
    office.tell("BatchSent", office.queued(out), Map.of());

    assertThat(list("ALL", "")).containsExactlyInAnyOrder(ready, broken, out);
    assertThat(list("READY", "")).containsExactly(ready);
    assertThat(list("TO_FIX", "")).containsExactly(broken);
    assertThat(list("ON_THE_WAY", "")).containsExactly(out);
    assertThat(list("REJECTED", "")).isEmpty();
    assertThat(list("NEEDS_PERSON", "")).isEmpty();
    assertThat(list("NO_ANSWER", "")).isEmpty();
    office.clinic.change(
        "update claim set state_at = now() - interval '8 days' where state = 'SUBMITTED'");
    assertThat(list("NO_ANSWER", "")).containsExactly(out);
    assertThat(list("FILING_NEAR", "")).isEmpty();
    office.clinic.change(
        "update deadline set due_on = current_date + 10 where claim_id = '" + ready + "'");
    assertThat(list("FILING_NEAR", "")).containsExactly(ready);
    assertThat(list("ALL", "&payerId=" + UUID.randomUUID())).isEmpty();
  }

  @Test
  void theListIsReadInPages() {
    List<UUID> all =
        List.of(
            office.claim(line("ZZ101", 1)),
            office.claim(line("ZZ102", 1)),
            office.claim(line("ZZ103", 1)));

    JsonNode first = page("ALL", "&limit=2");
    JsonNode second = page("ALL", "&limit=2&cursor=" + first.path("next").asString());

    assertThat(ids(first)).hasSize(2);
    assertThat(ids(second)).hasSize(1).doesNotContainAnyElementsOf(ids(first));
    assertThat(all).containsAll(ids(first)).containsAll(ids(second));
    assertThat(second.has("next")).isFalse();
  }

  private List<UUID> list(String view, String more) {
    return ids(page(view, more));
  }

  private JsonNode page(String view, String more) {
    Answer page =
        office.biller.get(
            CLAIMS + "?practiceId=" + office.clinic.practice + "&view=" + view + more);
    assertThat(page.status()).as("%s", page.body()).isEqualTo(200);
    return page.body();
  }

  private static List<UUID> ids(JsonNode page) {
    return page.path("items")
        .valueStream()
        .map(one -> UUID.fromString(one.path("id").asString()))
        .toList();
  }

  @ParameterizedTest
  @CsvSource({
    "ADJUDICATED_PAID, ZZN1, correct, 7",
    "CLOSED, ZZN1, void, 8",
    "ADJUDICATED_DENIED, , correct, payer-number-missing",
    "ADJUDICATED_PARTIAL, , void, payer-number-missing",
    "SUBMITTED, , correct, answer-open",
    "READY, , correct, claim-not-decided",
    "VOIDED, , void, claim-voided"
  })
  void correctAndVoidFollowTheRule(String state, String number, String what, String result) {
    UUID claim = office.claim(line("ZZ101", 1));
    office.decide(claim, state, number);

    Answer answer = office.again(claim, what, Map.of("reason", "Wrong modifier"));

    if (answer.status() == 202) {
      assertThat(office.submissions(claim)).containsExactly("1 " + result + " QUEUED");
      assertThat(office.scrub.ask("select payer_claim_number from claim_submission", String.class))
          .isEqualTo(number);
      assertThat(office.state(claim)).isEqualTo("QUEUED");
      assertThat(office.jobs()).hasSize(1);
    } else {
      assertThat(answer.problem()).isEqualTo(result);
      assertThat(office.state(claim)).isEqualTo(state);
      assertThat(office.submissions(claim)).isEmpty();
    }
  }

  @Test
  void aPayerWithoutCorrectionsGetsANewClaimOnlyWhenItAsked() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.decide(claim, "ADJUDICATED_DENIED", "ZZN1");
    office.clinic.change("update payer_rule set corrected_claim_policy = 'NEW_CLAIM_ONLY'");
    Map<String, Object> why = Map.of("reason", "Wrong modifier");

    assertThat(office.again(claim, "correct", why).problem()).isEqualTo("appeal-instead");
    assertThat(office.again(claim, "void", why).problem()).isEqualTo("void-not-accepted");
    Answer asked =
        office.again(claim, "correct", Map.of("reason", "On call", "payerAskedForNewClaim", true));

    assertThat(asked.status()).as("%s", asked.body()).isEqualTo(202);
    assertThat(office.submissions(claim)).containsExactly("1 1 QUEUED");
  }

  @Test
  void aCorrectionNeedsAReasonAndTheNewestVersion() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.decide(claim, "ADJUDICATED_PAID", "ZZN1");
    assertThat(office.again(claim, "correct", Map.of("reason", " ")).status()).isEqualTo(422);
    Answer stale =
        office.biller.send(
            "POST",
            CLAIMS + "/" + claim + "/correct",
            Map.of("reason", "x"),
            "If-Match",
            "\"0\"",
            "Idempotency-Key",
            UUID.randomUUID().toString());

    assertThat(stale.status()).isEqualTo(412);
    assertThat(office.submissions(claim)).isEmpty();
  }

  @Test
  void aChangeAfterSendingIsShownAndNeverSent() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.queued(claim);
    assertThat(office.view(claim).path("changedSince").asBoolean()).isFalse();

    office.clinic.change("update provider set taxonomy = 'ZZTAX00002'");

    assertThat(office.view(claim).path("changedSince").asBoolean()).isTrue();
  }

  @Test
  void aCoverageThatWasSentKeepsItsMember() {
    UUID claim = office.claim(line("ZZ101", 1));
    String address = AuthOffice.ROOT + "coverages/" + office.clinic.coverage;
    office.queued(claim);

    Answer refused = change(address, "ZZOTHER1");

    assertThat(refused.status()).as("%s", refused.body()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("coverage-used");
    office.tell(
        "BatchAbandoned",
        UUID.fromString(office.jobs().getFirst().path("payload").path("batchId").asString()),
        Map.of());
    assertThat(change(address, "ZZOTHER1").status()).isEqualTo(200);
  }

  private Answer change(String address, String member) {
    return change(
        address, office.scrub.ask("select payer_id from coverage", UUID.class), 1, member);
  }

  private Answer change(String address, UUID payer, int order, String member) {
    Api desk = office.clinic.desk;
    int version = office.scrub.ask("select version from coverage", Integer.class);
    return desk.send(
        "PUT",
        address,
        Map.of(
            "content",
            CoverageIT.coverage(payer, order, member, "2020-01-01", null),
            "status",
            "ACTIVE"),
        "If-Match",
        "\"" + version + "\"");
  }

  @Test
  void aCoverageWithAClaimKeepsItsPayerAndPlace() {
    office.claim(line("ZZ101", 1));
    UUID other =
        office.clinic.manager.post(AuthOffice.ROOT + "payers", PayerRuleIT.payer("ZZPAY09")).id();
    UUID own = office.scrub.ask("select payer_id from coverage", UUID.class);
    String address = AuthOffice.ROOT + "coverages/" + office.clinic.coverage;

    assertThat(change(address, other, 1, "ZZM1").problem()).isEqualTo("coverage-claimed");
    assertThat(change(address, own, 2, "ZZM1").problem()).isEqualTo("coverage-claimed");
    assertThatThrownBy(() -> office.clinic.change("update coverage set payer_id = '" + other + "'"))
        .hasMessageContaining("claim");
    assertThat(change(address, own, 1, "ZZM1").status()).isEqualTo(200);
  }

  @Test
  void aRuleThatComesLateStillSetsTheDeadline() {
    office.clinic.change("update payer_rule set effective = '[2020-01-01,2020-02-01)'");
    UUID claim = office.claim(line("ZZ101", 1));
    assertThat(office.view(claim).path("deadlines").size()).isZero();
    office.clinic.change("update payer_rule set effective = '[2020-01-01,)'");

    office.biller.send("POST", CLAIMS + "/" + claim + "/scrub", "");
    office.biller.send("POST", CLAIMS + "/" + claim + "/scrub", "");

    assertThat(office.view(claim).path("deadlines").findValuesAsString("dueOn"))
        .containsExactly(office.clinic.today.plusDays(90).toString());
  }

  @Test
  void aVisitThatSomebodyWantsBackIsNotSent() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.clinic.change(
        "update encounter set void_requested_by = '%s', void_reason = 'Wrong patient'"
            .formatted(office.clinic.office.with("CODER").id()));

    assertThat(office.send(claim).problem()).isEqualTo("nothing-ready");
    assertThat(office.biller.post(ClaimOffice.BATCHES, office.allReady()).problem())
        .isEqualTo("nothing-ready");
    assertThat(office.state(claim)).isEqualTo("READY");
  }

  @Test
  void sendingAndTakingBackAtOnceNeverDoBoth() {
    for (int round = 0; round < 5; round++) {
      UUID visit = office.scrub.finished(line("ZZ101", 1));
      UUID claim = office.of(visit);
      var turn = new AtomicInteger();

      List<Integer> answers =
          Api.together(
              2,
              () ->
                  turn.getAndIncrement() == 0
                      ? office.send(claim).status()
                      : takeBack(visit).status());

      assertThat(answers).containsOnlyOnce(409);
      boolean isSent = office.state(claim).equals("QUEUED");
      assertThat(office.submissions(claim)).hasSize(isSent ? 1 : 0);
      assertThat(
              office.scrub.ask(
                  "select state from encounter where id = '" + visit + "'", String.class))
          .isEqualTo(isSent ? "FINALIZED" : "VOIDED");
    }
  }

  @Test
  void aBillerOfAnotherClientOfTheCompanySeesAndSendsNothing() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID elsewhere = office.clinic.office.practice("LFP");
    Api other =
        office.biller.as(office.clinic.office.worker(List.of("BILLER"), false, elsewhere).token());

    assertThat(other.get(CLAIMS + "/" + claim).status()).isEqualTo(404);
    assertThat(sending(other, office.clinic.practice, claim)).isEqualTo(404);
    office.clinic.change(
        "update practice set address = own.address, tax_id_enc = own.tax_id_enc"
            + " from practice own where own.address is not null and practice.address is null");
    assertThat(sending(office.biller, elsewhere, claim)).isEqualTo(404);
    assertThat(office.state(claim)).isEqualTo("READY");
  }

  private static int sending(Api who, UUID practice, UUID claim) {
    return who.post(ClaimOffice.BATCHES, Map.of("practiceId", practice, "claimIds", List.of(claim)))
        .status();
  }

  @Test
  void aDayThatPassedIsMissedAndStays() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.clinic.change("update deadline set due_on = current_date - 3");

    office.clinic.office.inside(
        () -> {
          claims.missDeadlines();
          return null;
        });

    assertThat(office.view(claim).path("head").path("deadline").asString()).isEqualTo("MISSED");
    Answer due =
        office.biller.get(
            AuthOffice.ROOT
                + "deadlines?practiceId="
                + office.clinic.practice
                + "&state=MISSED&before="
                + office.clinic.today);
    assertThat(due.status()).as("%s", due.body()).isEqualTo(200);
    assertThat(due.body().path("items").findValuesAsString("claimId"))
        .containsExactly(claim.toString());
  }

  @Test
  void aStrangerSeesNoClaim() {
    UUID claim = office.claim(line("ZZ101", 1));
    ClaimOffice other = new ClaimOffice(database, transactions, port, rules, readers);

    assertThat(other.biller.get(CLAIMS + "/" + claim).status()).isEqualTo(404);
    assertThat(other.send(claim).problem()).isEqualTo("nothing-ready");
    assertThat(office.state(claim)).isEqualTo("READY");
  }

  @Test
  void theTrailNamesWhoLookedAndWhoSent() {
    UUID claim = office.claim(line("ZZ101", 1));
    office.view(claim);
    page("ALL", "");
    office.queued(claim);

    assertThat(office.rows("select action from audit_log"))
        .contains("PRACTICE_ADDRESS_CHANGED", "CLAIM_VIEWED", "CLAIMS_LISTED", "CLAIMS_SENT");
    assertThat(office.rows("select detail::text from audit_log where action like 'CLAIM%'"))
        .noneMatch(one -> one.contains("Testerson"));
  }
}
