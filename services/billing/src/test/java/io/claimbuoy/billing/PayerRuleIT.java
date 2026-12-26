package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import java.util.HashMap;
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
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class PayerRuleIT {

  private static final String PAYERS = "/api/billing/v1/payers";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Api api;
  private String payer;

  @BeforeEach
  void openAnOfficeWithAPayer() {
    office = new Office(database, transactions);
    api = new Api(port, office.with("BILLING_MANAGER").token());
    payer = PAYERS + "/" + api.post(PAYERS, payer("ZZPAY01")).id();
  }

  @Test
  void ruleOfServiceDateIsUsed() {
    Answer old = add(rule("2026-01-01", "2026-06-30", 90));
    Answer fresh = add(rule("2026-07-01", null, 45));

    assertThat(old.status()).isEqualTo(201);
    assertThat(fresh.status()).isEqualTo(201);
    assertThat(on("2026-06-30")).containsExactly(90);
    assertThat(on("2026-07-01")).containsExactly(45);
    assertThat(on("2025-12-31")).isEmpty();
  }

  @Test
  void overlapIsRefused() {
    add(rule("2026-01-01", "2026-06-30", 90));

    Answer touching = add(rule("2026-06-30", null, 45));

    assertThat(touching.status()).isEqualTo(422);
    assertThat(touching.problem()).isEqualTo("rule-overlaps");
    assertThat(on("2026-06-30")).containsExactly(90);
  }

  @Test
  void theDaysOfARuleCanBeCutToMakeRoom() {
    String rule = payer + "/rules/" + add(rule("2026-01-01", null, 90)).id();

    Answer cut = send("PUT", rule, rule("2026-01-01", "2026-06-30", 90));
    Answer fresh = add(rule("2026-07-01", null, 45));

    assertThat(cut.status()).isEqualTo(200);
    assertThat(fresh.status()).isEqualTo(201);
    assertThat(on("2026-07-01")).containsExactly(45);
  }

  @Test
  void onlyOneOfTwoPeopleWithTheSamePageChangesTheRules() {
    String read = api.get(payer).tag();

    Answer first = add(rule("2026-01-01", "2026-06-30", 90), read);
    Answer second = add(rule("2026-07-01", null, 45), read);

    assertThat(first.status()).isEqualTo(201);
    assertThat(second.status()).isEqualTo(412);
  }

  @Test
  void whatNeedsAnAuthorizationAndHowLongItTakesIsKept() {
    Map<String, Object> wanted = rule("2026-01-01", null, 90);
    wanted.put("authRequiredFor", List.of("ZZ3*", "ZZ401"));
    wanted.put("authUrgentHours", 72);
    wanted.put("authStandardDays", 7);

    var kept = add(wanted).body();

    assertThat(kept.path("authRequiredFor").valueStream().map(JsonNode::asString))
        .containsExactly("ZZ3*", "ZZ401");
    assertThat(kept.path("authUrgentHours").asInt()).isEqualTo(72);
    assertThat(kept.path("authStandardDays").asInt()).isEqualTo(7);
  }

  @Test
  void aRuleWithoutWordsAboutAuthorizationsNeedsNone() {
    var kept = add(rule("2026-01-01", null, 90)).body();

    assertThat(kept.path("authRequiredFor").isEmpty()).isTrue();
    assertThat(kept.has("authUrgentHours")).isFalse();
  }

  @Test
  void wrongTermsAreNamed() {
    Map<String, Object> wrong = rule("2026-07-01", "2026-06-30", 0);
    wrong.put("appealLevels", List.of(Map.of("days", 0, "basis", "SENT")));
    wrong.put("authRequiredFor", List.of("zz*3"));
    wrong.put("authUrgentHours", 0);
    wrong.put("authStandardDays", 366);
    wrong.put("noticePresumedDays", 61);
    wrong.put("overpaymentDays", 0);

    Answer answer = add(wrong);

    assertThat(answer.status()).isEqualTo(422);
    assertThat(answer.body().path("errors").findValuesAsString("pointer"))
        .containsExactly(
            "#/lastDay",
            "#/filingValue",
            "#/authRequiredFor",
            "#/authUrgentHours",
            "#/authStandardDays",
            "#/appealLevels",
            "#/noticePresumedDays",
            "#/overpaymentDays");
  }

  @Test
  void thePatienceWithAPayerIsKeptAndHasUsualValues() {
    Map<String, Object> patient = rule("2026-01-01", "2026-06-30", 90);
    patient.putAll(Map.of("fileAnswerHours", 48, "claimAnswerDays", 5, "decisionDays", 45));

    assertThat(patience(add(patient))).isEqualTo("48 5 45");
    assertThat(patience(add(rule("2026-07-01", null, 45)))).isEqualTo("24 3 21");
  }

  @Test
  void aPatienceWithoutAnEndIsNamed() {
    Map<String, Object> wrong = rule("2026-01-01", null, 90);
    wrong.putAll(Map.of("fileAnswerHours", 0, "claimAnswerDays", 366, "decisionDays", 0));

    assertThat(add(wrong).body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/fileAnswerHours", "#/claimAnswerDays", "#/decisionDays");
  }

  private static String patience(Answer rule) {
    assertThat(rule.status()).as("%s", rule.body()).isEqualTo(201);
    return "%d %d %d"
        .formatted(
            rule.body().path("fileAnswerHours").asInt(),
            rule.body().path("claimAnswerDays").asInt(),
            rule.body().path("decisionDays").asInt());
  }

  @Test
  void readersLearnAllRulesWithEveryChange() {
    add(rule("2026-01-01", "2026-06-30", 90));
    add(rule("2026-07-01", null, 45));

    List<JsonNode> events = announced("PayerChanged");

    assertThat(events).extracting(event -> event.path("rules").size()).containsExactly(0, 1, 2);
    assertThat(events.getLast().path("electronicId").asString()).isEqualTo("ZZPAY01");
    assertThat(events.getLast().path("rules").findValuesAsString("firstDay"))
        .containsExactly("2026-07-01", "2026-01-01");
  }

  @Test
  void aNumberIsNoNameAndNothingIsNoDay() {
    Map<String, Object> numbered = new HashMap<>(payer("ZZPAY03"));
    numbered.put("name", 314);

    assertThat(api.post(PAYERS, numbered).status()).isEqualTo(400);
    assertThat(api.get(PAYERS + "/" + UUID.randomUUID() + "/rules?day=").status()).isEqualTo(400);
  }

  @Test
  void aPayerIsKnownOncePerTenant() {
    Answer twice = api.post(PAYERS, payer("ZZPAY01"));
    Office other = new Office(database, transactions);
    Api elsewhere = api.as(other.with("BILLING_MANAGER").token());

    assertThat(twice.problem()).isEqualTo("electronic-id-taken");
    assertThat(elsewhere.get(payer).status()).isEqualTo(404);
    assertThat(elsewhere.post(PAYERS, payer("ZZPAY01")).status()).isEqualTo(201);
  }

  @Test
  void payersAreFoundByNameAndId() {
    Map<String, Object> other = new HashMap<>(payer("ZZPAY02"));
    other.put("name", "North 100% Plan");
    api.post(PAYERS, other);

    assertThat(found("zzpay0")).containsExactly("ZZPAY01", "ZZPAY02");
    assertThat(found("north")).containsExactly("ZZPAY02");
    assertThat(found("0%25 p")).containsExactly("ZZPAY02");
    assertThat(found("PAY02")).isEmpty();
    assertThat(found("_")).isEmpty();
    assertThat(api.get(PAYERS + "?q=" + "x".repeat(61)).status()).isEqualTo(422);
  }

  private List<String> found(String text) {
    return api.get(PAYERS + "?q=" + text.replace(" ", "%20"))
        .body()
        .path("items")
        .valueStream()
        .map(item -> item.path("electronicId").asString())
        .toList();
  }

  @Test
  void aBillerReadsButDoesNotWrite() {
    Api biller = api.as(office.with("BILLER").token());

    assertThat(biller.get(PAYERS).body().path("items").size()).isEqualTo(1);
    assertThat(biller.post(PAYERS, payer("ZZPAY09")).status()).isEqualTo(403);
  }

  @Test
  void aReasonMeansOneThingForAPayerAndGroup() {
    String roles = "/api/billing/v1/adjustment-roles";
    Map<String, Object> wanted =
        Map.of("group", "PATIENT", "reasonCode", "ZZ016", "role", "DENIAL");
    Map<String, Object> forOnePayer = new HashMap<>(wanted);
    forOnePayer.put("payerId", payer.substring(payer.lastIndexOf('/') + 1));

    Answer added = api.post(roles, wanted);
    Answer twice = api.post(roles, wanted);
    Answer exact = api.post(roles, forOnePayer);
    Answer changed =
        api.send(
            "PUT",
            roles + "/" + added.id(),
            Map.of("role", "PATIENT_NONCOVERED"),
            "If-Match",
            added.tag());

    assertThat(added.status()).isEqualTo(201);
    assertThat(twice.problem()).isEqualTo("reason-taken");
    assertThat(exact.status()).isEqualTo(201);
    assertThat(changed.status()).isEqualTo(200);
    assertThat(announced("RoleMapChanged"))
        .extracting(event -> event.path("role").asString())
        .containsExactly("DENIAL", "DENIAL", "PATIENT_NONCOVERED");
    assertThat(api.get(roles + "?limit=1").body().path("next").asString()).isNotEmpty();
  }

  private Answer add(Map<String, Object> rule) {
    return add(rule, api.get(payer).tag());
  }

  private Answer add(Map<String, Object> rule, String tag) {
    return api.send(
        "POST",
        payer + "/rules",
        rule,
        "If-Match",
        tag,
        "Idempotency-Key",
        UUID.randomUUID().toString());
  }

  private Answer send(String method, String path, Map<String, Object> rule) {
    return api.send(method, path, rule, "If-Match", api.get(payer).tag());
  }

  private List<Integer> on(String day) {
    return api.get(payer + "/rules?day=" + day)
        .body()
        .path("items")
        .valueStream()
        .map(rule -> rule.path("filingValue").asInt())
        .toList();
  }

  private List<JsonNode> announced(String type) {
    return office
        .inside(
            () ->
                database
                    .sql("select payload::text from outbox where type = ? order by created_at, id")
                    .param(type)
                    .query(String.class)
                    .list())
        .stream()
        .map(JsonMapper.shared()::readTree)
        .map(event -> event.has("payload") ? event.path("payload") : event)
        .toList();
  }

  static Map<String, Object> payer(String electronicId) {
    return Map.of(
        "electronicId",
        electronicId,
        "name",
        "Demo Health",
        "kind",
        "COMMERCIAL",
        "claimFilingIndicator",
        "ZZ",
        "supportsAttachments",
        false);
  }

  static Map<String, Object> rule(String first, String last, int filing) {
    Map<String, Object> rule =
        new HashMap<>(
            Map.of(
                "firstDay",
                first,
                "filingUnit",
                "DAY",
                "filingValue",
                filing,
                "secondaryFilingBasis",
                "PRIMARY_REMIT_DATE",
                "correctedClaimPolicy",
                "FREQ_7_8",
                "correctedFilingDays",
                180,
                "priorAuthRoute",
                "X12_278",
                "appealLevels",
                List.of(Map.of("days", 180, "basis", "SENT")),
                "noticePresumedDays",
                5,
                "omitsPatientShareInReversal",
                false));
    if (last != null) {
      rule.put("lastDay", last);
    }
    return rule;
  }
}
