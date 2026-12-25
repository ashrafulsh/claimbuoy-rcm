package io.claimbuoy.billing;

import static io.claimbuoy.billing.AuthOffice.AUTHS;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.PriorAuths;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.time.Instant;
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
class PriorAuthIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private PriorAuths authorizations;
  @Autowired private List<EventReader> readers;

  private AuthOffice clinic;

  @BeforeEach
  void openAnOffice() {
    clinic = new AuthOffice(database, transactions, port, "X12_278");
  }

  @Test
  void aRequestIsWrittenSentAndApproved() {
    UUID request = clinic.sent(2);

    assertThat(clinic.jobs()).containsExactly("RequestAuthorization " + request + " 0 5");
    JsonNode waiting = shown(request);
    assertThat(waiting.path("state").asString()).isEqualTo("SENT");
    assertThat(waiting.path("sentBy").asString()).isEqualTo("X12_278");
    assertThat(
            Duration.between(
                Instant.parse(waiting.path("sentAt").asString()),
                Instant.parse(waiting.path("dueAt").asString())))
        .isEqualTo(Duration.ofDays(7));

    clinic.tell(readers, clinic.answer(request, "APPROVED", "ZZA77", 2));

    JsonNode approved = shown(request);
    assertThat(clinic.row(request)).isEqualTo("APPROVED ZZA77 2 0");
    assertThat(approved.path("endsOn").asString()).isEqualTo(clinic.today.plusDays(90).toString());
    assertThat(approved.path("patientNumber").asString()).isEqualTo("P00000001");
    assertThat(approved.path("lastName").asString()).isEqualTo("Testerson");
    assertThat(approved.path("providerName").asString()).isEqualTo("Ada Demo");
  }

  @Test
  void whatIsWrongInARequestIsNamed() {
    Map<String, Object> wrong =
        clinic.wanted(
            clinic.line("ZZ999", 1),
            clinic.line("ZZ301", 0),
            clinic.line("ZZ301", 1),
            Map.of("code", "ZZ302", "units", 1, "firstDay", "2026-07-02", "lastDay", "2026-07-01"),
            Map.of("code", "ZZ303", "units", 1, "firstDay", "2019-07-02", "lastDay", "2020-07-01"),
            Map.of("code", "ZZ304", "units", 1, "firstDay", "2026-07-02", "lastDay", "2027-07-02"));

    Answer refused = clinic.desk.post(AUTHS, wrong);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(pointers(refused))
        .contains(
            "#/lines/0/code",
            "#/lines/1/units",
            "#/lines/2/code",
            "#/lines/3/lastDay",
            "#/lines/4/firstDay",
            "#/lines/5/lastDay");
  }

  @Test
  void aProviderOrACoverageOfAnotherPracticeIsRefused() {
    UUID other = clinic.office.practice("OTH");
    UUID provider =
        new Api(port, clinic.office.with("TENANT_ADMIN").token())
            .post(AuthOffice.ROOT + "providers", ProvidersIT.provider(other, "9000000015"))
            .id();
    Map<String, Object> wrong = clinic.wanted(clinic.line("ZZ301", 1));
    wrong.put("providerId", provider);
    assertThat(pointers(clinic.desk.post(AUTHS, wrong))).containsExactly("#/providerId");

    wrong.put("providerId", clinic.provider);
    wrong.put("coverageId", UUID.randomUUID());
    assertThat(pointers(clinic.desk.post(AUTHS, wrong))).containsExactly("#/coverageId");
    assertThat(clinic.desk.post(AUTHS, Map.of()).status()).isEqualTo(422);
  }

  @Test
  void anAnswerBeforeTheNextRoundIsNotLost() {
    UUID request = clinic.sent(2);

    assertThat(clinic.send(request).problem()).isEqualTo("asked-just-now");
    clinic.tell(readers, clinic.answer(request, "PENDED", null, null));
    clinic.tell(readers, clinic.answer(request, "PENDED", null, null));
    clinic.change("update prior_auth set asked_at = asked_at - interval '2 minutes'");
    assertThat(clinic.send(request).status()).isEqualTo(202);
    clinic.tell(readers, clinic.answer(request, "PARTIAL", "ZZA5", 1));

    assertThat(clinic.row(request)).isEqualTo("PARTIAL ZZA5 1 0");
    assertThat(clinic.history(request)).containsExactly("PENDED true", "PARTIAL true");
    assertThat(clinic.jobs()).last().isEqualTo("RequestAuthorization " + request + " 1 5");
  }

  @Test
  void aLaterAnswerDoesNotChangeADecision() {
    UUID request = clinic.sent(2);
    clinic.tell(readers, clinic.answer(request, "APPROVED", "ZZA5", 2));
    clinic.tell(readers, clinic.answer(request, "APPROVED", "ZZA6", 2));
    clinic.tell(readers, clinic.answer(request, "DENIED", null, 0));
    clinic.tell(readers, clinic.answer(request, "PENDED", null, null));

    assertThat(clinic.row(request)).isEqualTo("APPROVED ZZA5 2 0");
    assertThat(clinic.history(request))
        .containsExactly("APPROVED true", "APPROVED false", "DENIED false", "PENDED false");
  }

  @Test
  void anAnswerForACancelledRequestIsKeptButChangesNothing() {
    UUID request = clinic.approved(2);
    String tag = clinic.desk.get(AUTHS + "/" + request).tag();
    assertThat(cancel(request, "\"0\"").status()).isEqualTo(412);
    assertThat(cancel(request, tag).status()).isEqualTo(200);
    assertThat(cancel(request, clinic.desk.get(AUTHS + "/" + request).tag()).problem())
        .isEqualTo("not-approved");

    clinic.tell(readers, clinic.answer(request, "APPROVED", "ZZA9", 2));

    assertThat(clinic.row(request)).isEqualTo("CANCELLED ZZA1 2 0");
    assertThat(clinic.history(request))
        .containsExactly("APPROVED true", "CANCELLED true", "APPROVED false");
  }

  @Test
  void twoAnswersOfOneRequestInOneReadingAreMerged() {
    UUID request = clinic.sent(2);

    clinic.tell(
        readers,
        clinic.answer(request, "PENDED", null, null),
        clinic.answer(request, "APPROVED", "ZZA5", 2),
        clinic.answer(request, "PENDED", null, null));

    assertThat(clinic.row(request)).isEqualTo("APPROVED ZZA5 2 0");
  }

  @Test
  void anApprovalAfterAFailureInOneReadingStillCountsForAPendedRequest() {
    UUID request = clinic.sent(2);
    clinic.tell(readers, clinic.answer(request, "PENDED", null, null));

    clinic.tell(
        readers,
        clinic.answer(request, "FAILED", null, null),
        clinic.answer(request, "APPROVED", "ZZA5", 2));

    assertThat(clinic.row(request)).isEqualTo("APPROVED ZZA5 2 0");
    assertThat(clinic.history(request))
        .containsExactly("PENDED true", "FAILED false", "APPROVED true");
  }

  @Test
  void aLineWithoutACodeIsNamed() {
    Map<String, Object> line = clinic.line("ZZ301", 1);
    line.remove("code");

    assertThat(clinic.desk.post(AUTHS, clinic.wanted(line)).status()).isIn(400, 422);
  }

  @Test
  void aPayerWithoutARouteIsAskedByPhone() {
    AuthOffice phone = new AuthOffice(database, transactions, port, "NONE");
    UUID request = phone.written(2);

    assertThat(phone.send(request).problem()).isEqualTo("payer-takes-no-requests");
    assertThat(phone.jobs()).isEmpty();
    Answer denied = phone.record(request, phone.decision("DENIED", null, 0));

    assertThat(denied.status()).isEqualTo(200);
    assertThat(phone.row(request)).isEqualTo("DENIED 0 0");
    assertThat(phone.record(request, phone.decision("APPROVED", "ZZA1", 1)).problem())
        .isEqualTo("already-decided");
  }

  @ParameterizedTest
  @CsvSource({
    "APPROVED, , 1, #/number #/lines",
    "APPROVED, a b, 1, #/number",
    "APPROVED, ZZA1, 0, #/lines",
    "PARTIAL, ZZA1, -1, #/lines/0/units #/lines"
  })
  void aRecordedAnswerIsChecked(String state, String number, int units, String wrong) {
    UUID request = clinic.sent(2);

    Answer refused = clinic.record(request, clinic.decision(state, number, units));

    assertThat(refused.status()).isEqualTo(422);
    assertThat(String.join(" ", pointers(refused))).isEqualTo(wrong);
  }

  @Test
  void aRecordedAnswerNamesEachCodeOnce() {
    UUID request = clinic.sent(2);
    Map<String, Object> said = clinic.decision("APPROVED", "ZZA1", 2);
    said.put("lines", List.of(clinic.line("ZZ302", 1), clinic.line("ZZ301", 1)));

    assertThat(pointers(clinic.record(request, said))).containsExactly("#/lines", "#/lines/0/code");
  }

  @Test
  void theNeedIsAnsweredFromTheRuleAndTheApprovedUnits() {
    assertThat(need("ZZ101", 1, 0)).isEqualTo("NOT_NEEDED");
    assertThat(need("ZZ301", 1, 0)).isEqualTo("MISSING");
    clinic.approved(2);
    assertThat(need("ZZ301", 2, 90)).isEqualTo("COVERED");
    assertThat(need("ZZ301", 3, 0)).isEqualTo("NOT_ENOUGH_UNITS");
    assertThat(need("ZZ301", 1, 91)).isEqualTo("EXPIRED");
  }

  @Test
  void thePayerIsAskedAgainEverySixHoursAndGivenUpAtTheEnd() {
    UUID silent = clinic.sent(2);
    UUID pended = clinic.sent(2);
    clinic.tell(readers, clinic.answer(pended, "PENDED", null, null));

    followUp();
    assertThat(clinic.jobs()).hasSize(2);
    clinic.change("update prior_auth set asked_at = asked_at - interval '361 minutes'");
    followUp();
    assertThat(clinic.jobs())
        .hasSize(4)
        .contains(
            "RequestAuthorization " + silent + " 1 1", "RequestAuthorization " + pended + " 1 1");

    clinic.change("update prior_auth set round = 60, asked_at = asked_at - interval '361 minutes'");
    followUp();

    assertThat(clinic.jobs()).hasSize(4);
    assertThat(clinic.row(silent)).isEqualTo("FAILED NO_ANSWER 0");
    assertThat(clinic.row(pended)).isEqualTo("PENDED 0");
    assertThat(clinic.history(silent)).containsExactly("FAILED true");
  }

  @Test
  void anAuthorizationEndsWhenItsLastDayIsOver() {
    UUID ended = clinic.approved(2);
    clinic.change("update prior_auth_line set valid = '[2026-01-01,2026-02-01)'");
    UUID open = clinic.approved(2);

    followUp();

    assertThat(clinic.row(ended)).isEqualTo("EXPIRED ZZA1 2 0");
    assertThat(clinic.row(open)).isEqualTo("APPROVED ZZA1 2 0");
  }

  @Test
  void theListsShowTheMostUrgentFirst() {
    UUID draft = clinic.written(1);
    UUID soon = clinic.sent(1);
    UUID late = clinic.sent(1);
    UUID ending = clinic.approved(1);
    UUID denied = clinic.sent(1);
    clinic.tell(readers, clinic.answer(denied, "DENIED", null, 0));
    clinic.change(
        "update prior_auth set due_at = now() - interval '1 hour' where id = '" + late + "'");
    assertThat(clinic.shown("&tab=ENDING")).isEmpty();
    clinic.change(
        "update prior_auth_line set valid = daterange(current_date - 5, current_date + 5)"
            + " where prior_auth_id = '"
            + ending
            + "'");

    assertThat(clinic.shown("")).containsExactly(denied, ending, late, soon, draft);
    assertThat(clinic.shown("&tab=WAITING")).containsExactly(late, soon);
    assertThat(clinic.shown("&tab=LATE")).containsExactly(late);
    assertThat(clinic.shown("&tab=ENDING")).containsExactly(ending);
    assertThat(clinic.shown("&tab=DENIED")).containsExactly(denied);
    assertThat(clinic.shown("&patientId=" + clinic.patient)).hasSize(5);
    assertThat(clinic.shown("&patientId=" + UUID.randomUUID())).isEmpty();
    assertThat(shown(late).path("late").asBoolean()).isTrue();
  }

  @Test
  void everyPageGoesOnWhereTheOneBeforeEnded() {
    for (int number = 0; number < 5; number++) {
      clinic.sent(1);
    }
    clinic.change("update prior_auth set due_at = null");

    Answer first = page("WAITING", "");
    Answer second = page("WAITING", "&cursor=" + first.body().path("next").asString());
    Answer third = page("WAITING", "&cursor=" + second.body().path("next").asString());

    assertThat(List.of(first, second, third))
        .flatExtracting(one -> one.body().path("items").valueStream().toList())
        .extracting(item -> item.path("id").asString())
        .doesNotHaveDuplicates()
        .hasSize(5);
    assertThat(third.body().has("next")).isFalse();
    assertThat(page("WAITING", "&cursor=bm9uc2Vuc2U").status()).isEqualTo(400);
  }

  @Test
  void theTextsOfThePayerAreReadFromTheOtherService() {
    UUID request = clinic.sent(1);
    assertThat(clinic.desk.get(AUTHS + "/" + request + "/words").problem())
        .isEqualTo("answer-unavailable");

    StubExchange.LOCAL.texts(request, "CALL THE NURSE LINE");

    assertThat(
            clinic
                .desk
                .get(AUTHS + "/" + request + "/words")
                .body()
                .path("texts")
                .get(0)
                .asString())
        .isEqualTo("CALL THE NURSE LINE");
  }

  @Test
  void theOtherServiceReadsWhatToAsk() {
    UUID request = clinic.sent(2);

    Answer question =
        new Api(port, SignedTokens.LOCAL.service("edi"))
            .send(
                "GET",
                "/internal/v1/prior-auths/" + request + "/question",
                "",
                "X-CB-Tenant",
                clinic.office.tenant.toString());

    assertThat(question.status()).as("%s", question.body()).isEqualTo(200);
    assertThat(question.body().path("trace").asString()).matches("[A-F0-9]{20}");
    assertThat(question.body().path("route").asString()).isEqualTo("X12_278");
    assertThat(question.body().path("urgent").asBoolean()).isFalse();
    assertThat(question.body().path("memberId").asString()).isEqualTo(clinic.member);
    assertThat(question.body().path("payerCode").asString()).isEqualTo("ZZPAY03");
    assertThat(question.body().path("subscriber").path("lastName").asString())
        .isEqualTo("Testerson");
    assertThat(question.body().path("performer").path("lastName").asString()).isEqualTo("Demo");
    assertThat(question.body().path("lines").get(0).path("units").asInt()).isEqualTo(2);
    assertThat(question.body().has("patient")).isFalse();
  }

  @Test
  void aRequestIsOnlyForThoseWhoMayAndEveryStepIsRecorded() {
    UUID request = clinic.sent(1);
    Api auditor = new Api(port, clinic.office.with("AUDITOR").token());
    Api coder = new Api(port, clinic.office.with("POSTER").token());

    assertThat(auditor.get(AUTHS + "/" + request).status()).isEqualTo(200);
    assertThat(auditor.send("POST", AUTHS + "/" + request + "/send", "").status()).isEqualTo(403);
    assertThat(coder.get(AUTHS + "/" + request).status()).isEqualTo(403);
    assertThat(
            clinic.office.inside(
                () ->
                    database
                        .sql("select action from audit_log where action like 'AUTHORIZATION%'")
                        .query(String.class)
                        .list()))
        .contains("AUTHORIZATION_ADDED", "AUTHORIZATION_SENT", "AUTHORIZATION_VIEWED");
    assertThat(need("ZZ301", 1, 0)).isEqualTo("MISSING");
    assertThat(
            clinic.office.inside(
                () ->
                    database
                        .sql(
                            "select count(*) from audit_log where entity_id = ?"
                                + " and action = 'AUTHORIZATION_VIEWED'")
                        .param(clinic.coverage)
                        .query(Integer.class)
                        .single()))
        .isEqualTo(1);
  }

  private Answer page(String tab, String more) {
    return clinic.desk.get(AUTHS + "?practiceId=" + clinic.practice + "&limit=2&tab=" + tab + more);
  }

  private Answer cancel(UUID request, String tag) {
    return clinic.desk.send("POST", AUTHS + "/" + request + "/cancel", "", "If-Match", tag);
  }

  private String need(String code, int units, int inDays) {
    Answer need =
        clinic.desk.get(
            AUTHS
                + "/need?coverageId=%s&code=%s&on=%s&units=%s"
                    .formatted(clinic.coverage, code, clinic.today.plusDays(inDays), units));
    assertThat(need.status()).as("%s", need.body()).isEqualTo(200);
    return need.body().path("result").asString();
  }

  private JsonNode shown(UUID request) {
    return clinic.desk.get(AUTHS + "/" + request).body().path("request");
  }

  private void followUp() {
    clinic.office.inside(
        () -> {
          authorizations.followUp();
          return null;
        });
  }

  private static List<String> pointers(Answer refused) {
    return refused
        .body()
        .path("errors")
        .valueStream()
        .map(error -> error.path("pointer").asString())
        .toList();
  }
}
