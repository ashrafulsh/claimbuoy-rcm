package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class EligibilityIT {

  private static final String ROOT = "/api/billing/v1/";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private StringRedisTemplate redis;
  @Autowired private EligibilityChecks checks;
  @Autowired private List<EventReader> readers;

  private Office office;
  private Api desk;
  private String patient;
  private String member;
  private StubExchange.Line line;
  private String checksOf;
  private UUID coverage;

  @BeforeEach
  void registerAPatient() {
    office = new Office(database, transactions);
    desk = new Api(port, office.with("FRONT_DESK").token());
    UUID payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
    patient =
        desk.post(
                ROOT + "patients",
                Map.of(
                    "practiceId",
                    office.practice("QFP"),
                    "details",
                    PatientIT.details("Wobble", "Testerson", "1980-02-29"),
                    "coverages",
                    List.of()))
            .id()
            .toString();
    member = "ZZM" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    line = StubExchange.LOCAL.of(member);
    coverage =
        desk.post(
                ROOT + "patients/" + patient + "/coverages",
                CoverageIT.coverage(payer, 1, member, "2026-01-01", null))
            .id();
    checksOf = ROOT + "coverages/" + coverage + "/eligibility-checks";
  }

  @Test
  void theAnswerIsShownAtOnceAndWrittenByTheEvent() {
    Answer answer = ask(Map.of());

    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    assertThat(answer.body().path("state").asString()).isEqualTo("ACTIVE");
    assertThat(answer.body().path("copayCents").asLong()).isEqualTo(2000);
    assertThat(answer.body().path("serviceType").asString()).isEqualTo("ZA");
    assertThat(stateOf(answer.id())).isEqualTo("REQUESTED");

    tell(answer.id(), line.says);

    assertThat(row(answer.id())).isEqualTo("ACTIVE 2000");
    assertThat(desk.get(ROOT + "eligibility-checks/" + answer.id()).body().path("state").asString())
        .isEqualTo("ACTIVE");
  }

  @Test
  void thePayerIsAskedAboutTheRightPerson() {
    Answer answer = ask(Map.of());

    var wish = line.asked.getFirst();
    assertThat(wish.path("trace").asString()).matches("[A-Z0-9]{20}");
    assertThat(wish.path("payerCode").asString()).isEqualTo("ZZPAY01");
    assertThat(wish.path("subscriber").path("lastName").asString()).isEqualTo("Testerson");
    assertThat(wish.path("patient").isMissingNode() || wish.path("patient").isNull()).isTrue();
    Answer question =
        new Api(port, SignedTokens.LOCAL.service("edi"))
            .send(
                "GET",
                "/internal/v1/eligibility-checks/" + answer.id() + "/question",
                "",
                "X-CB-Tenant",
                office.tenant.toString());
    assertThat(question.status()).isEqualTo(200);
    for (String part : List.of("trace", "npi", "payerName", "memberId", "onDate", "subscriber")) {
      assertThat(question.body().path(part)).as(part).isEqualTo(wish.path(part));
    }
  }

  @Test
  void anAnswerIsKeptForTheDayUntilTheCoverageChanges() {
    UUID first = ask(Map.of()).id();
    tell(first, line.says);

    assertThat(ask(Map.of()).id()).isEqualTo(first);
    assertThat(line.asked).hasSize(1);
    String key =
        "cb:%s:elig:%s:ZA:%s"
            .formatted(office.tenant, coverage, LocalDate.now(ZoneId.of("America/Chicago")));
    assertThat(redis.opsForValue().get(key)).isEqualTo("ACTIVE " + first);
    assertThat(redis.getExpire(key)).isBetween(1L, 86_400L);

    UUID second = ask(Map.of("again", true)).id();
    tell(second, line.says);
    assertThat(second).isNotEqualTo(first);

    office.inside(() -> database.sql("update coverage set version = version + 1").update());
    assertThat(ask(Map.of()).id()).isNotIn(first, second);
    assertThat(line.asked).hasSize(3);
  }

  @Test
  void aNewerAnswerWinsOverTheKeptOne() {
    tell(ask(Map.of()).id(), line.says);
    line.status = 503;
    UUID newer = ask(Map.of("again", true)).id();
    tell(newer, StubExchange.findings("INACTIVE", Map.of()));
    line.status = 200;

    assertThat(ask(Map.of()).id()).isNotEqualTo(newer);
    assertThat(line.asked).hasSize(3);
  }

  @Test
  void aSilentPayerIsAskedLater() {
    line.status = 503;

    Answer waiting = ask(Map.of());

    assertThat(waiting.status()).isEqualTo(202);
    assertThat(waiting.body().path("state").asString()).isEqualTo("PENDING");
    assertThat(jobs()).containsExactly("CheckEligibility " + waiting.id() + " 5");
    tell(waiting.id(), StubExchange.findings("ACTIVE", Map.of()));
    assertThat(stateOf(waiting.id())).isEqualTo("ACTIVE");
  }

  @Test
  void timeoutBecomesPending() {
    line.held = new CountDownLatch(1);
    try {
      Instant begun = Instant.now();
      Answer waiting = ask(Map.of());

      assertThat(waiting.status()).isEqualTo(202);
      assertThat(Duration.between(begun, Instant.now()))
          .isBetween(Duration.ofSeconds(1), Duration.ofSeconds(4));
    } finally {
      line.held.countDown();
    }
  }

  @Test
  void twoClicksAskOnce() throws Exception {
    line.held = new CountDownLatch(1);
    CompletableFuture<Answer> first = CompletableFuture.supplyAsync(() -> ask(Map.of()));
    Awaitility.await().until(() -> !line.asked.isEmpty());

    Answer second = ask(Map.of("again", true));
    line.held.countDown();

    assertThat(second.status()).isEqualTo(202);
    assertThat(second.id()).isEqualTo(first.get().id());
    assertThat(line.asked).hasSize(1);
  }

  @Test
  void lateAnswerAfterRetryCountsOnce() {
    line.status = 503;
    UUID check = ask(Map.of()).id();

    tell(check, StubExchange.findings("FAILED", Map.of("trouble", "NO_ANSWER")));
    tell(check, StubExchange.findings("ACTIVE", Map.of("copayCents", 1500)));
    tell(check, StubExchange.findings("INACTIVE", Map.of()));
    tell(check, StubExchange.findings("FAILED", Map.of("trouble", "NO_ANSWER")));

    assertThat(row(check)).isEqualTo("ACTIVE 1500");
  }

  @Test
  void anAnswerOfAnotherTenantChangesNothing() {
    line.status = 503;
    UUID check = ask(Map.of()).id();
    Office stranger = new Office(database, transactions);

    stranger.inside(
        () -> {
          reader().apply(List.of(event(stranger, check, line.says)));
          return null;
        });

    assertThat(stateOf(check)).isEqualTo("PENDING");
  }

  @Test
  void whatNobodyAnswersIsFollowedUp() {
    line.status = 503;
    UUID old = ask(Map.of()).id();
    UUID lost =
        office.inside(
            () ->
                database
                    .sql(
                        """
                        insert into eligibility_check
                          (tenant_id, practice_id, coverage_id, coverage_version, service_type,
                           on_date, source, requested_at)
                        select tenant_id, practice_id, id, version, '30', current_date, 'PERSON',
                               now() - interval '2 minutes' from coverage returning id
                        """)
                    .query(UUID.class)
                    .single());
    office.inside(
        () ->
            database
                .sql(
                    "update eligibility_check set requested_at = now() - interval '7 hours'"
                        + " where id = ?")
                .param(old)
                .update());

    followUp();

    assertThat(stateOf(old)).isEqualTo("FAILED");
    assertThat(stateOf(lost)).isEqualTo("PENDING");
    assertThat(jobs()).contains("CheckEligibility " + lost + " 5");
  }

  @Test
  void aQuestionThatGotLostInTheQueueIsQueuedAgainOnceAnHour() {
    line.status = 503;
    UUID check = ask(Map.of()).id();
    followUp();
    assertThat(jobs()).hasSize(1);
    office.inside(
        () ->
            database
                .sql("update eligibility_check set queued_at = now() - interval '61 minutes'")
                .update());

    followUp();
    followUp();

    assertThat(jobs()).hasSize(2).containsOnly("CheckEligibility " + check + " 5");
  }

  @Test
  void aCrowdOfLostQuestionsIsQueuedFiveHundredAtATime() {
    ask(Map.of());
    office.inside(
        () ->
            database
                .sql(
                    """
                    insert into eligibility_check
                      (tenant_id, practice_id, coverage_id, coverage_version, service_type, on_date,
                       source, requested_at)
                    select tenant_id, practice_id, id, version, '30', current_date + ahead,
                           'PERSON', now() - interval '2 minutes'
                      from coverage, generate_series(1, 501) ahead
                    """)
                .update());
    int before = jobs().size();

    followUp();
    int first = jobs().size();
    followUp();

    assertThat(first - before).isEqualTo(500);
    assertThat(jobs()).hasSize(before + 501);
  }

  private void followUp() {
    office.inside(
        () -> {
          checks.followUp();
          return null;
        });
  }

  @Test
  void anAnswerThatIsNotWrittenYetCannotBeApplied() {
    UUID check = ask(Map.of()).id();

    assertThat(desk.send("POST", ROOT + "eligibility-checks/" + check + "/apply", "").problem())
        .isEqualTo("answer-on-its-way");
  }

  @Test
  void anEndedCoverageIsAppliedOnce() {
    line.says = StubExchange.findings("INACTIVE", Map.of("endedOn", "2026-11-30"));
    UUID check = answered();
    String address = ROOT + "eligibility-checks/" + check + "/apply";

    assertThat(desk.send("POST", address, "").status()).isEqualTo(200);

    assertThat(covered()).isEqualTo(member + " 2026-11-30");
    assertThat(desk.send("POST", address, "").status()).isEqualTo(412);
  }

  @Test
  void theMemberIdOfThePayerIsApplied() {
    line.says = StubExchange.findings("ACTIVE", Map.of("otherMember", true, "texts", true));
    UUID check = answered();
    StubExchange.LOCAL.words(check, "ZZMNEW01", "CALL US");

    Answer words = desk.get(ROOT + "eligibility-checks/" + check + "/words");
    assertThat(words.body().path("memberId").asString()).isEqualTo("ZZMNEW01");
    assertThat(words.body().path("texts").get(0).asString()).isEqualTo("CALL US");
    assertThat(desk.send("POST", ROOT + "eligibility-checks/" + check + "/apply", "").status())
        .isEqualTo(200);

    assertThat(covered()).isEqualTo("ZZMNEW01 ");
  }

  @Test
  void anAnswerThatAgreesHasNothingToApply() {
    UUID check = answered();

    assertThat(desk.send("POST", ROOT + "eligibility-checks/" + check + "/apply", "").problem())
        .isEqualTo("nothing-to-apply");
  }

  @Test
  void strangeQuestionsAreNamed() {
    Answer wrong = ask(Map.of("serviceType", "z!", "onDate", "1999-01-01"));

    assertThat(wrong.status()).isEqualTo(422);
    assertThat(wrong.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/serviceType", "#/onDate");
    assertThat(line.asked).isEmpty();
  }

  @Test
  void theListIsPagedAndEachLookIsRecorded() {
    tell(ask(Map.of()).id(), line.says);
    tell(ask(Map.of("again", true)).id(), line.says);

    Answer first = desk.get(checksOf + "?limit=1");
    Answer second = desk.get(checksOf + "?limit=1&cursor=" + first.body().path("next").asString());

    assertThat(first.body().path("items").size()).isEqualTo(1);
    assertThat(second.body().path("items").size()).isEqualTo(1);
    assertThat(second.body().has("next")).isFalse();
    assertThat(actions()).contains("ELIGIBILITY_CHECKED", "ELIGIBILITY_VIEWED");
  }

  private UUID answered() {
    UUID check = ask(Map.of()).id();
    tell(check, line.says);
    return check;
  }

  private Answer ask(Map<String, Object> wanted) {
    return desk.send("POST", checksOf, wanted);
  }

  private void tell(UUID check, Map<String, Object> findings) {
    office.inside(
        () -> {
          reader().apply(List.of(event(office, check, findings)));
          return null;
        });
  }

  private EventReader reader() {
    return readers.stream()
        .filter(one -> one.name().equals("eligibility"))
        .findFirst()
        .orElseThrow();
  }

  private static Event event(Office office, UUID check, Map<String, Object> findings) {
    Map<String, Object> payload = new HashMap<>(findings);
    payload.put("checkId", check);
    Event event =
        new Event(
            UUID.randomUUID(),
            "EligibilityAnswered",
            1,
            Instant.now(),
            office.tenant,
            UUID.randomUUID(),
            UUID.randomUUID(),
            "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01",
            JsonMapper.shared().valueToTree(payload));
    assertThat(
            EventContract.faults("cb.edi.answer.v1", JsonMapper.shared().writeValueAsString(event)))
        .isEmpty();
    return event;
  }

  private String stateOf(UUID check) {
    return text("select state from eligibility_check where id = ?", check);
  }

  private String row(UUID check) {
    return text(
        "select concat_ws(' ', state, copay_cents) from eligibility_check where id = ?", check);
  }

  private String covered() {
    var content =
        desk.get(ROOT + "patients/" + patient + "/coverages")
            .body()
            .path("items")
            .get(0)
            .path("content");
    return content.path("memberId").asString() + " " + content.path("lastDay").asString();
  }

  private String text(String sql, UUID id) {
    return office.inside(() -> database.sql(sql).param(id).query(String.class).single());
  }

  private List<String> jobs() {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select concat_ws(' ', type, payload -> 'payload' ->> 'checkId',
                                     headers ->> 'priority')
                      from outbox where channel = 'RABBIT' and destination = 'cb.edi.inquiry'
                     order by seq
                    """)
                .query(String.class)
                .list());
  }

  private List<String> actions() {
    return office.inside(
        () -> database.sql("select action from audit_log").query(String.class).list());
  }
}
