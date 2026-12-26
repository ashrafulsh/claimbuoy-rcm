package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.codes;
import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
class FindingIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;

  private ScrubOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ScrubOffice(database, transactions, port, rules);
  }

  @Test
  void aRightVisitPassesTheFirstTime() {
    JsonNode run = office.latest(office.finished(line("ZZ101", 1)));

    assertThat(codes(run)).isEmpty();
    assertThat(run.path("firstPass").asBoolean()).isTrue();
    assertThat(run.path("setNumber").asInt()).isEqualTo(1);
  }

  @Test
  void aCheckBeforeTheVisitIsFinalTakesNoFirstPassAway() {
    UUID right = office.opened(line("ZZ101", 1));
    assertThat(office.checked(right).path("firstPass").asBoolean()).isFalse();
    office.finish(right);
    assertThat(office.latest(right).path("firstPass").asBoolean()).isTrue();
  }

  @Test
  void aCheckBeforeTheVisitIsFinalGivesNoFirstPassLater() {
    UUID wrong = office.opened(line("ZZ301", 1));
    office.checked(wrong);
    office.finish(wrong);
    office.clinic.approved(1);

    JsonNode run = office.checked(wrong);

    assertThat(codes(run)).isEmpty();
    assertThat(run.path("firstPass").asBoolean()).isFalse();
  }

  @Test
  void aCheckedVisitIsCheckedAgainWhenItIsSaved() {
    UUID visit = office.opened(line("ZZ101", 1));
    assertThat(codes(office.checked(visit))).isEmpty();

    office.save(visit, line("ZZ301", 1));
    assertThat(codes(office.latest(visit))).containsExactly("AUTH-001");

    office.save(visit, line("ZZ101", 1));
    assertThat(codes(office.latest(visit))).isEmpty();
  }

  @Test
  void aVisitThatNobodyCheckedIsNotCheckedBySaving() {
    UUID visit = office.opened(line("ZZ101", 1));

    office.save(visit, line("ZZ301", 1));

    assertThat(office.ask("select count(*) from scrub_run", Long.class)).isZero();
  }

  @Test
  void anOverrideDuringANewCheckIsNeverLost() {
    UUID visit = office.opened(line("ZZ301", 1));
    JsonNode finding = office.checked(visit).path("findings").path(0);

    AtomicInteger turn = new AtomicInteger();
    Api.together(
        6,
        () ->
            turn.getAndIncrement() == 0
                ? office.override(office.manager, finding, "Fine").status()
                : finalized(visit));

    assertThat(office.latest(visit).path("findings").path(0).path("overridden").asBoolean())
        .isEqualTo(accepted(finding));
  }

  private int finalized(UUID visit) {
    String address = ScrubOffice.VISITS + "/" + visit;
    return office
        .coder
        .send("POST", address + "/finalize", "", "If-Match", office.coder.get(address).tag())
        .status();
  }

  private boolean accepted(JsonNode finding) {
    return office.ask(
        "select state = 'OVERRIDDEN' from scrub_finding where id = '"
            + finding.path("id").asString()
            + "'",
        Boolean.class);
  }

  @Test
  void namesRuleVersionAndInputs() {
    UUID visit = office.finished(line("ZZ301", 1));

    JsonNode run = office.latest(visit);

    assertThat(codes(run)).containsExactly("AUTH-001");
    assertThat(run.path("firstPass").asBoolean()).isFalse();
    JsonNode finding = run.path("findings").path(0);
    assertThat(finding.path("message").asString())
        .isEqualTo("Line 1: ZZ301 needs an authorization.");
    assertThat(finding.path("lineNo").asInt()).isEqualTo(1);
    assertThat(finding.path("target").asString()).isEqualTo("AUTHORIZATION");
    assertThat(
            office.ask(
                "select concat_ws(' ', code, inputs ->> 'line.code', inputs ->> 'line.auth')"
                    + " from scrub_finding",
                String.class))
        .isEqualTo("AUTH-001 ZZ301 MISSING");
  }

  @Test
  void anAuthorizationThatComesLaterEndsTheFindingButIsNoFirstPass() {
    UUID visit = office.finished(line("ZZ301", 1));
    office.clinic.approved(1);

    JsonNode run = office.checked(visit);

    assertThat(codes(run)).isEmpty();
    assertThat(run.path("firstPass").asBoolean()).isFalse();
    assertThat(office.latest(visit).path("id")).isEqualTo(run.path("id"));
  }

  @Test
  void unitsThatThisVisitTookAreItsOwn() {
    office.clinic.approved(1);

    assertThat(codes(office.latest(office.finished(line("ZZ301", 1))))).isEmpty();
    assertThat(codes(office.latest(office.finished(changed(line("ZZ301", 1), "modifiers", "76")))))
        .containsExactly("AUTH-002");
  }

  @Test
  void whatOtherListsSayBecomesFindings() {
    office.clinic.listEdits();
    Map<String, Object> content = office.content(line("ZZ101", 3), line("ZZ102", 1));
    content.put("diagnoses", List.of("ZZD01", "ZZD77"));
    UUID visit = office.added(content);

    JsonNode run = office.checked(visit);

    assertThat(run.path("findings").valueStream().map(one -> one.path("message").asString()))
        .containsExactly(
            "Diagnosis 2: ZZD77 is not a valid code on " + office.clinic.today + ".",
            "Line 2: ZZ102 is part of ZZ101 on the same day.",
            "Line 1: at most 2 units of ZZ101 are paid.");
  }

  @Test
  void theSameServiceOnTwoVisitsIsFoundUntilOneIsTakenBack() {
    UUID first = office.finished(line("ZZ101", 1));
    UUID second = office.finished(line("ZZ101", 1));

    assertThat(codes(office.latest(second))).containsExactly("DUP-001");
    assertThat(codes(office.checked(first))).containsExactly("DUP-001");
    String address = ScrubOffice.VISITS + "/" + second;
    assertThat(
            office
                .coder
                .send(
                    "POST",
                    address + "/void",
                    Map.of("reason", "Twice"),
                    "If-Match",
                    office.coder.get(address).tag())
                .status())
        .isEqualTo(200);
    assertThat(codes(office.checked(first))).isEmpty();
    assertThat(office.coder.send("POST", address + "/scrub", "").problem())
        .isEqualTo("encounter-voided");
    assertThat(office.coder.get(list("")).body().path("items").size()).isZero();
  }

  @Test
  void theSameContentIsNotCheckedTwice() {
    UUID visit = office.finished(line("ZZ301", 1));

    JsonNode again = office.checked(visit);

    assertThat(again.path("id")).isEqualTo(office.latest(visit).path("id"));
    assertThat(office.ask("select count(*) from scrub_run", Long.class)).isEqualTo(1);
    assertThat(office.ask("select count(*) from scrub_finding", Long.class)).isEqualTo(1);
  }

  @Test
  void manyChecksAtOnceLeaveOneLatestRun() {
    UUID visit = office.opened(line("ZZ301", 1));

    List<Integer> answers =
        Api.together(
            8,
            () ->
                office
                    .coder
                    .send("POST", ScrubOffice.VISITS + "/" + visit + "/scrub", "")
                    .status());

    assertThat(answers).containsOnly(200);
    assertThat(office.ask("select count(*) from scrub_run where is_latest", Long.class))
        .isEqualTo(1);
    assertThat(office.ask("select count(*) from scrub_finding", Long.class)).isEqualTo(1);
  }

  @Test
  void anOverrideHoldsUntilTheContentChanges() {
    UUID visit = office.opened(line("ZZ301", 1));
    JsonNode finding = office.checked(visit).path("findings").path(0);

    assertThat(office.override(office.coder, finding, "No").status()).isEqualTo(403);
    assertThat(office.override(office.manager, finding, " ").status()).isEqualTo(422);
    Answer done = office.override(office.manager, finding, "The payer said so by phone");
    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    assertThat(done.body().path("findings").path(0).path("overridden").asBoolean()).isTrue();
    assertThat(office.override(office.manager, finding, "Again").problem())
        .isEqualTo("finding-overridden");

    office.clinic.change("update scrub_run set is_latest = false");
    office.finish(visit);
    assertThat(office.latest(visit).path("findings").path(0).path("overridden").asBoolean())
        .isTrue();

    UUID other = office.opened(line("ZZ302", 1));
    JsonNode found = office.checked(other).path("findings").path(0);
    assertThat(office.override(office.manager, found, "Fine").status()).isEqualTo(200);
    String address = ScrubOffice.VISITS + "/" + other;
    office.coder.send(
        "PUT",
        address,
        office.content(line("ZZ302", 2)),
        "If-Match",
        office.coder.get(address).tag());
    JsonNode next = office.checked(other).path("findings").path(0);
    assertThat(next.path("code").asString()).isEqualTo("AUTH-001");
    assertThat(next.path("overridden").asBoolean()).isFalse();
    assertThat(office.override(office.manager, found, "Late").problem()).isEqualTo("finding-old");
  }

  @Test
  void anOverrideOutlivesTheNight() {
    UUID visit = office.opened(line("ZZ301", 1));
    office.override(office.manager, office.checked(visit).path("findings").path(0), "Fine");
    office.clinic.change(
        "insert into scrub_run (tenant_id, practice_id, encounter_id, service_date, rule_set_id,"
            + " set_number,"
            + " subject_hash, content_hash, errors, warnings, micros, is_latest)"
            + " select tenant_id, practice_id, encounter_id, service_date, rule_set_id, set_number,"
            + " repeat('a', 64), content_hash, 0, 0, 0, false from scrub_run");
    office.clinic.change("update scrub_run set is_latest = false");
    assertThat(office.ask("select count(distinct content_hash) from scrub_run", Long.class))
        .isEqualTo(1);
    office.finish(visit);

    assertThat(office.latest(visit).path("findings").path(0).path("overridden").asBoolean())
        .isTrue();
  }

  @Test
  void aFindingNeverChangesItsWords() {
    office.finished(line("ZZ301", 1));

    for (String sql :
        List.of(
            "update scrub_finding set message = 'x'",
            "update scrub_finding set inputs = '{}'",
            "delete from scrub_finding",
            "update scrub_run set errors = 0")) {
      assertThatThrownBy(() -> office.clinic.change(sql))
          .as(sql)
          .hasMessageMatching("(?s).*(never changes|permission denied).*");
    }
  }

  @Test
  void theWorklistCountsAndNames() {
    UUID visit = office.finished(line("ZZ301", 1));
    office.finished(line("ZZ302", 1));

    JsonNode groups =
        office
            .coder
            .get(AuthOffice.ROOT + "scrub-findings/groups?practiceId=" + office.clinic.practice)
            .body()
            .path("items");
    assertThat(groups.size()).isEqualTo(1);
    assertThat(groups.path(0).path("code").asString()).isEqualTo("AUTH-001");
    assertThat(groups.path(0).path("count").asInt()).isEqualTo(2);
    JsonNode page = office.coder.get(list("&code=AUTH-001&limit=1")).body();
    assertThat(page.path("items").path(0).path("lastName").asString()).isEqualTo("Testerson");
    JsonNode next =
        office.coder.get(list("&limit=1&cursor=" + page.path("next").asString())).body();
    assertThat(
            Set.of(
                page.path("items").path(0).path("encounterId").asString(),
                next.path("items").path(0).path("encounterId").asString()))
        .hasSize(2)
        .contains(visit.toString());
    assertThat(next.has("next")).isFalse();
    assertThat(office.coder.get(list("&code=PAIR-001")).body().path("items").size()).isZero();
    assertThat(office.coder.get(list("&cursor=nonsense")).status()).isEqualTo(400);
  }

  @Test
  void noPatientDataInInputs() {
    office.clinic.listEdits();
    office.finished(line("ZZ301", 1), line("ZZ101", 3), line("ZZ102", 1));
    office.finished(line("ZZ301", 1), line("ZZ101", 1));

    assertThat(
            office.ask(
                "select count(*) from scrub_finding where inputs::text || message ~* "
                    + "'wobble|testerson|1980|"
                    + office.clinic.member
                    + "'",
                Long.class))
        .isZero();
    assertThat(office.ask("select count(*) from scrub_finding", Long.class)).isGreaterThan(4);
  }

  private String list(String more) {
    return AuthOffice.ROOT + "scrub-findings?practiceId=" + office.clinic.practice + more;
  }

  private static Map<String, Object> changed(Map<String, Object> line, String field, String value) {
    line.put(field, List.of(value));
    return line;
  }
}
