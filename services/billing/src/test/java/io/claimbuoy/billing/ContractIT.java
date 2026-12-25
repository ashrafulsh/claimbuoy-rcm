package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class ContractIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final String CONTRACTS = ROOT + "contracts";
  private static final String SCHEDULES = ROOT + "fee-schedules";
  private static final String FEES =
      "code,modifier,place_of_service,amount\nZZ101,,,100.00\nZZ102,,,33.33\nZZ201,,,90.00\n";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private StringRedisTemplate redis;
  @Autowired private MeterRegistry metrics;

  private Office office;
  private Api api;
  private UUID practice;
  private UUID payer;
  private UUID schedule;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    practice = office.practice("QFP");
    api = new Api(port, office.with("BILLING_MANAGER").token());
    payer = payer("ZZPAY01");
    schedule = schedule(payer, "v1", "2026-01-01", null);
    load(schedule, FEES);
  }

  @Test
  void aClaimIsPricedWithEveryStep() {
    UUID contract = activated("2026-01-01", null, feeTerms());

    Answer quote =
        quote(practice, "2026-07-01", line("ZZ101", 2, 300_00), line("ZZ201", 1, 120_00));

    assertThat(expected(quote)).containsExactly(220_00L, 45_00L);
    assertThat(quote.body().path("contractId").asString()).isEqualTo(contract.toString());
    assertThat(quote.body().path("lines").get(0).path("steps").findValuesAsString("kind"))
        .containsExactly("CONTRACT", "TERM", "FEE", "BASE", "REDUCTION", "ROUNDED", "CHARGE");
    assertThat(redis.keys("cb:" + office.tenant + ":price:*"))
        .containsExactlyInAnyOrder(
            "cb:" + office.tenant + ":price:" + contract + ":1:ZZ101",
            "cb:" + office.tenant + ":price:" + contract + ":1:ZZ201");
    assertThat(redis.getExpire("cb:" + office.tenant + ":price:" + contract + ":1:ZZ101"))
        .isBetween(1L, 600L);
    assertThat(quote(practice, "2026-07-01", line("ZZ101", 2, 300_00), line("ZZ201", 1, 120_00)))
        .extracting(Answer::body)
        .isEqualTo(quote.body());
  }

  @Test
  void aLineWithoutAPriceSaysWhyAndIsCounted() {
    double before = missing("NO_CONTRACT");
    assertThat(reasons(quote(practice, "2026-07-01", line("ZZ101", 1, 1))))
        .containsExactly("NO_CONTRACT");
    assertThat(missing("NO_CONTRACT")).isEqualTo(before + 1);

    activated("2026-01-01", null, List.of(term(10, "ZZ1*", "FEE_SCHEDULE", "110")));

    assertThat(reasons(quote(practice, "2026-07-01", line("ZZ199", 1, 1), line("ZZ201", 1, 1))))
        .containsExactly("NO_FEE", "NO_TERM");
    assertThat(redis.keys("cb:" + office.tenant + ":price:*"))
        .singleElement()
        .asString()
        .endsWith(":ZZ201");
    assertThat(reasons(quote(practice, "2025-12-31", line("ZZ101", 1, 1))))
        .containsExactly("NO_CONTRACT");
    assertThat(reasons(quote(UUID.randomUUID(), "2026-07-01", line("ZZ101", 1, 1))))
        .containsExactly("NO_CONTRACT");
  }

  @Test
  void aScheduleThatEndedGivesNoFee() {
    UUID half = schedule(payer, "half", "2026-01-01", "2026-06-30");
    load(half, FEES);
    Map<String, Object> term = term(10, "*", "FEE_SCHEDULE", "100");
    term.put("feeScheduleId", half);
    activated("2026-01-01", null, List.of(term));

    assertThat(expected(quote(practice, "2026-06-30", line("ZZ101", 1, 1))))
        .containsExactly(100_00L);
    assertThat(reasons(quote(practice, "2026-07-01", line("ZZ101", 1, 1))))
        .containsExactly("NO_FEE");
  }

  @Test
  void serviceDateChoosesVersion() {
    UUID first = activated("2026-01-01", null, List.of(flat(10, "*", 1_00)));
    UUID second = activated("2026-07-01", null, List.of(flat(10, "*", 2_00)));

    assertThat(expected(quote(practice, "2026-06-30", line("ZZ101", 1, 1)))).containsExactly(1_00L);
    assertThat(expected(quote(practice, "2026-07-01", line("ZZ101", 1, 1)))).containsExactly(2_00L);
    JsonNode old = api.get(CONTRACTS + "/" + first).body().path("head");
    assertThat(old.path("lastDay").asString()).isEqualTo("2026-06-30");
    assertThat(old.path("status").asString()).isEqualTo("ACTIVE");
    assertThat(api.get(CONTRACTS + "/" + second).body().path("head").path("version").asInt())
        .isEqualTo(2);

    activated("2026-01-01", null, List.of(flat(10, "*", 3_00)));
    assertThat(api.get(CONTRACTS + "/" + first).body().path("head").path("status").asString())
        .isEqualTo("ENDED");
    assertThat(expected(quote(practice, "2026-06-30", line("ZZ101", 1, 1)))).containsExactly(3_00L);
  }

  @Test
  void theTrailTellsWhatWasAgreed() {
    Answer draft = draft("2026-01-01", null, feeTerms());
    Answer changed =
        change(idOf(draft), draft.tag(), content("2026-02-01", null, List.of(flat(10, "*", 7_77))));
    activate(changed);

    assertThat(trail("CONTRACT"))
        .containsSubsequence("CONTRACT_ADDED", "CONTRACT_CHANGED", "CONTRACT_ACTIVATED")
        .contains("2026-01-01 to open", "2026-02-01 to open", "cents=777", "reductions 100, 50");
  }

  @Test
  void aPercentBehindManyCodesIsInTheTrail() {
    Map<String, Object> term = term(10, "*", "FEE_SCHEDULE", "110");
    term.put("codes", IntStream.range(1000, 1200).mapToObj(number -> "ZZ" + number).toList());
    Answer draft = draft("2026-01-01", null, List.of(term));
    term.put("percent", "11");

    change(idOf(draft), draft.tag(), content("2026-01-01", null, List.of(term)));

    assertThat(trail("CONTRACT")).contains("percent=110]", "percent=11]", "ZZ1000", "ZZ1199");
  }

  @Test
  void theTrailTellsWhichContractGaveWay() {
    activated("2026-01-01", null, List.of(flat(10, "*", 1_00)));
    activated("2026-07-01", null, List.of(flat(10, "*", 2_00)));
    assertThat(trail("CONTRACT")).contains("2026-01-01 to 2026-06-30").doesNotContain("ENDED");

    activated("2026-01-01", null, List.of(flat(10, "*", 3_00)));
    assertThat(trail("CONTRACT")).contains("ENDED");
  }

  @Test
  void codesOfAllTermsAreLimitedTogether() {
    List<Map<String, Object>> terms = new ArrayList<>();
    for (int priority = 1; priority <= 11; priority++) {
      Map<String, Object> term = flat(priority, "*", 1);
      term.put("codes", IntStream.range(1000, 1200).mapToObj(number -> "ZZ" + number).toList());
      terms.add(term);
    }
    Map<String, Object> wanted = content("2026-01-01", null, terms);
    wanted.putAll(Map.of("practiceId", practice, "payerId", payer));

    assertThat(pointers(api.post(CONTRACTS, wanted))).containsExactly("#/terms");
    terms.removeLast();
    wanted.put("terms", terms);
    assertThat(api.post(CONTRACTS, wanted).status()).isEqualTo(201);
  }

  @Test
  void daysFarAwayAreRefused() {
    Map<String, Object> wanted = content("0206-01-01", "2200-01-01", feeTerms());
    wanted.putAll(Map.of("practiceId", practice, "payerId", payer));

    assertThat(pointers(api.post(CONTRACTS, wanted))).containsExactly("#/firstDay", "#/lastDay");
  }

  @Test
  void overlapRefused() {
    activated("2026-01-01", null, feeTerms());
    Answer inside = draft("2026-03-01", "2026-03-31", feeTerms());

    assertThat(activate(inside).problem()).isEqualTo("days-inside-another");
    assertThatThrownBy(
            () ->
                office.inside(() -> database.sql("update contract set status = 'ACTIVE'").update()))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("contract_one_at_a_time");
  }

  @Test
  void activeIsImmutable() {
    Answer draft = draft("2026-01-01", null, feeTerms());
    Map<String, Object> other = content("2026-01-01", null, List.of(flat(10, "*", 1)));
    Answer changed = change(idOf(draft), draft.tag(), other);
    assertThat(changed.status()).isEqualTo(200);
    assertThat(change(idOf(draft), draft.tag(), other).status()).isEqualTo(412);
    Answer active = activate(changed);

    assertThat(change(idOf(draft), active.tag(), other).problem()).isEqualTo("not-a-draft");
    assertThat(activate(active).problem()).isEqualTo("not-a-draft");
    assertThat(expected(quote(practice, "2026-07-01", line("ZZ101", 1, 5)))).containsExactly(1L);
  }

  @Test
  void aScheduleInUseTakesNoOtherFile() {
    activated("2026-01-01", null, feeTerms());

    Answer again = api.upload(SCHEDULES + "/" + schedule + "/file", FEES);

    assertThat(again.problem()).isEqualTo("load-not-possible");
    assertThat(api.get(SCHEDULES + "/" + schedule).body().path("status").asString())
        .isEqualTo("ACTIVE");
  }

  @Test
  void aContractNeedsTermsAndLoadedSchedules() {
    assertThat(activate(draft("2026-01-01", null, List.of())).problem()).isEqualTo("terms-missing");
    UUID empty = schedule(payer, "empty", "2026-01-01", null);
    Map<String, Object> term = term(10, "*", "FEE_SCHEDULE", "100");
    term.put("feeScheduleId", empty);

    assertThat(activate(draft("2026-01-01", null, List.of(term))).problem())
        .isEqualTo("fee-schedule-not-checked");
  }

  @Test
  void onlyOneOfManyActivationsWins() {
    Answer draft = draft("2026-01-01", null, feeTerms());

    List<Answer> answers = Api.together(6, () -> activate(draft));

    assertThat(answers).extracting(Answer::status).containsOnlyOnce(200).containsOnly(200, 412);
  }

  @Test
  void versionsAreCountedWhenManyAreWrittenAtOnce() {
    List<Answer> drafts =
        Api.together(6, () -> draft("2026-01-01", null, List.of(flat(10, "*", 1))));

    assertThat(drafts)
        .extracting(one -> one.body().path("head").path("version").asInt())
        .containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6);
  }

  @Test
  void anEndedContractPaysUntilItsLastDay() {
    UUID id = activated("2026-01-01", null, List.of(flat(10, "*", 1_00)));
    String tag = api.get(CONTRACTS + "/" + id).tag();

    assertThat(end(id, tag, "2025-12-31").status()).isEqualTo(422);
    assertThat(end(id, "\"99\"", "2026-06-30").status()).isEqualTo(412);
    assertThat(end(id, tag, "2026-06-30").status()).isEqualTo(200);

    assertThat(expected(quote(practice, "2026-06-30", line("ZZ101", 1, 1)))).containsExactly(1_00L);
    assertThat(reasons(quote(practice, "2026-07-01", line("ZZ101", 1, 1))))
        .containsExactly("NO_CONTRACT");
  }

  @Test
  void wrongTermsAreNamed() {
    Map<String, Object> strange = term(10, "*", "FEE_SCHEDULE", "110");
    strange.put("feeScheduleId", schedule(payer("ZZPAY02"), "v1", "2026-01-01", null));
    Map<String, Object> both = flat(20, "zz*", -1);
    both.put("percent", "1000");
    Map<String, Object> wanted =
        content(
            "2026-01-01",
            "2025-01-01",
            List.of(strange, both, term(20, "*", "FEE_SCHEDULE", "1.23456")));
    wanted.put("reductions", List.of("100", "101"));
    wanted.putAll(Map.of("practiceId", practice, "payerId", payer));

    assertThat(pointers(api.post(CONTRACTS, wanted))).containsExactly("#/lastDay", "#/reductions");

    wanted.put("reductions", List.of("100", "50"));
    wanted.remove("lastDay");
    assertThat(pointers(api.post(CONTRACTS, wanted)))
        .containsExactly(
            "#/terms/0/feeScheduleId",
            "#/terms/1/codes",
            "#/terms/1/percent",
            "#/terms/1/flatCents",
            "#/terms/2/percent",
            "#/terms/2/priority");
  }

  @ParameterizedTest
  @CsvSource({"0", "10000", "0.5", "-1"})
  void strangeUnitsAreRefused(String units) {
    Map<String, Object> line = new HashMap<>(line("ZZ101", 1, 1));
    line.put("units", new BigDecimal(units));

    assertThat(quote(practice, "2026-07-01", line).status()).isIn(400, 422);
  }

  @Test
  void theLargestAmountsAreStillExact() {
    load(schedule, "code,modifier,place_of_service,amount\nZZ101,,,99999999.99\n");
    activated("2026-01-01", null, List.of(term(10, "*", "FEE_SCHEDULE", "250")));

    assertThat(expected(quote(practice, "2026-07-01", line("ZZ101", 9_999, 1))))
        .containsExactly(249_974_999_975_003L);
  }

  @Test
  void anotherTenantAndAnotherPracticeSeeNothing() {
    UUID contract = activated("2026-01-01", null, feeTerms());
    UUID other = office.practice("MGO");
    Office elsewhere = new Office(database, transactions);
    Api stranger = api.as(elsewhere.with("BILLING_MANAGER").token());
    Api neighbour = api.as(office.worker(List.of("BILLING_MANAGER"), false, other).token());

    for (Api outsider : List.of(stranger, neighbour)) {
      assertThat(outsider.get(CONTRACTS + "/" + contract).status()).isEqualTo(404);
      assertThat(outsider.get(CONTRACTS).body().path("items")).isEmpty();
      assertThat(
              outsider
                  .send(
                      "POST",
                      ROOT + "pricing/quote",
                      question(practice, "2026-07-01", line("ZZ101", 1, 1)))
                  .body()
                  .path("lines")
                  .findValuesAsString("reason"))
          .containsExactly("NO_CONTRACT");
    }
    assertThat(stranger.get(SCHEDULES + "/" + schedule).status()).isEqualTo(404);
    assertThat(stranger.upload(SCHEDULES + "/" + schedule + "/file", FEES).status()).isEqualTo(404);
  }

  @Test
  void aFeeFileWithADuplicateIsRefusedWhole() {
    UUID other = schedule(payer, "v2", "2026-01-01", null);

    Answer loaded =
        api.upload(
            SCHEDULES + "/" + other + "/file",
            "code,modifier,place_of_service,amount\nZZ101,,,1\nZZ101,Z1,,1\nZZ101,,,2\n");

    assertThat(loaded.body().path("status").asString()).isEqualTo("REFUSED");
    assertThat(loaded.body().path("badRows").findValuesAsString("line")).containsExactly("4");
    assertThat(office.count("fee_schedule_line")).isEqualTo(3);
  }

  @Test
  void aCodeWithTooManyFeesIsRefused() {
    UUID other = schedule(payer, "v2", "2026-01-01", null);
    String rows =
        IntStream.range(0, 201)
            .mapToObj(
                number ->
                    "ZZ101,%c%c,,1\n"
                        .formatted((char) ('A' + number / 26), (char) ('A' + number % 26)))
            .collect(Collectors.joining());

    Answer loaded =
        api.upload(
            SCHEDULES + "/" + other + "/file", "code,modifier,place_of_service,amount\n" + rows);

    assertThat(loaded.body().path("status").asString()).isEqualTo("REFUSED");
    assertThat(loaded.body().path("badRows").findValuesAsString("detail"))
        .containsExactly("ZZ101 has more than 200 fees.");
    assertThat(office.count("fee_schedule_line")).isEqualTo(3);
    assertThat(trail("FEE_SCHEDULE")).contains("UPLOADED", "CHECKED", "REFUSED");
  }

  @Test
  void halfAMillionFeesAreLoaded() {
    UUID large = schedule(payer, "large", "2026-01-01", null);
    String rows =
        IntStream.range(0, 500_000)
            .mapToObj(number -> "ZZ" + number + ",,,100.00\n")
            .collect(Collectors.joining());
    long begun = System.nanoTime();

    Answer loaded =
        api.upload(
            SCHEDULES + "/" + large + "/file", "code,modifier,place_of_service,amount\n" + rows);

    assertThat(loaded.body().path("rows").asInt()).isEqualTo(500_000);
    assertThat((System.nanoTime() - begun) / 1_000_000_000).isLessThan(60);
  }

  private String trail(String subject) {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select string_agg(action || ' ' || detail::text, ' ' order by seq)
                      from audit_log where entity_type = :subject
                    """)
                .param("subject", subject)
                .query(String.class)
                .single());
  }

  private double missing(String reason) {
    return metrics.counter("cb.price.missing", "reason", reason).count();
  }

  private UUID payer(String electronicId) {
    return api.post(
            ROOT + "payers",
            Map.of(
                "electronicId", electronicId,
                "name", "Demo Health",
                "kind", "COMMERCIAL",
                "claimFilingIndicator", "ZC",
                "supportsAttachments", false))
        .id();
  }

  private UUID schedule(UUID payer, String version, String first, String last) {
    Map<String, Object> wanted =
        new HashMap<>(
            Map.of("payerId", payer, "name", "Demo fees", "version", version, "firstDay", first));
    if (last != null) {
      wanted.put("lastDay", last);
    }
    return api.post(SCHEDULES, wanted).id();
  }

  private void load(UUID id, String fees) {
    Answer loaded = api.upload(SCHEDULES + "/" + id + "/file", fees);
    assertThat(loaded.body().path("status").asString()).isEqualTo("CHECKED");
  }

  private UUID activated(String first, String last, List<Map<String, Object>> terms) {
    Answer active = activate(draft(first, last, terms));
    assertThat(active.status()).as("%s", active.body()).isEqualTo(200);
    return idOf(active);
  }

  private Answer draft(String first, String last, List<Map<String, Object>> terms) {
    Map<String, Object> wanted = content(first, last, terms);
    wanted.putAll(Map.of("practiceId", practice, "payerId", payer));
    Answer added = api.post(CONTRACTS, wanted);
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    return added;
  }

  private Answer change(UUID id, String tag, Map<String, Object> content) {
    return api.send("PUT", CONTRACTS + "/" + id, content, "If-Match", tag);
  }

  private Answer activate(Answer read) {
    return act(idOf(read), "activate", read.tag(), "");
  }

  private Answer end(UUID id, String tag, String last) {
    return act(id, "end", tag, Map.of("lastDay", last));
  }

  private Answer act(UUID id, String act, String tag, Object body) {
    return api.send(
        "POST",
        CONTRACTS + "/" + id + "/" + act,
        body,
        "Idempotency-Key",
        UUID.randomUUID().toString(),
        "If-Match",
        tag);
  }

  private Answer quote(UUID practice, String day, Map<?, ?>... lines) {
    return api.send("POST", ROOT + "pricing/quote", question(practice, day, lines));
  }

  private Map<String, Object> question(UUID practice, String day, Map<?, ?>... lines) {
    return Map.of(
        "practiceId", practice, "payerId", payer, "serviceDate", day, "lines", List.of(lines));
  }

  private List<Map<String, Object>> feeTerms() {
    return List.of(term(10, "ZZ1*", "FEE_SCHEDULE", "110"), term(20, "*", "FEE_SCHEDULE", "100"));
  }

  private Map<String, Object> term(int priority, String mask, String method, String percent) {
    return new HashMap<>(
        Map.of(
            "priority", priority,
            "codes", List.of(mask),
            "method", method,
            "feeScheduleId", schedule,
            "percent", percent,
            "lesserOfCharge", percent.equals("110"),
            "multipleProcedureGroup", "A"));
  }

  private static Map<String, Object> flat(int priority, String mask, long cents) {
    return new HashMap<>(
        Map.of(
            "priority",
            priority,
            "codes",
            List.of(mask),
            "method",
            "FLAT",
            "flatCents",
            cents,
            "lesserOfCharge",
            false));
  }

  private static Map<String, Object> content(
      String first, String last, List<Map<String, Object>> terms) {
    Map<String, Object> content =
        new HashMap<>(
            Map.of(
                "name",
                "QFP-ZZPAY01",
                "firstDay",
                first,
                "reductions",
                List.of("100", "50"),
                "terms",
                new ArrayList<>(terms)));
    if (last != null) {
      content.put("lastDay", last);
    }
    return content;
  }

  private static Map<String, Object> line(String code, int units, long charge) {
    return Map.of("code", code, "units", units, "chargeCents", charge);
  }

  private static UUID idOf(Answer contract) {
    return UUID.fromString(contract.body().path("head").path("id").asString());
  }

  private static List<Long> expected(Answer quote) {
    assertThat(quote.status()).as("%s", quote.body()).isEqualTo(200);
    return quote
        .body()
        .path("lines")
        .valueStream()
        .map(line -> line.path("expectedCents").asLong())
        .toList();
  }

  private static List<String> reasons(Answer quote) {
    return quote.body().path("lines").findValuesAsString("reason");
  }

  private static List<String> pointers(Answer refused) {
    assertThat(refused.status()).isEqualTo(422);
    return refused.body().path("errors").findValuesAsString("pointer");
  }
}
