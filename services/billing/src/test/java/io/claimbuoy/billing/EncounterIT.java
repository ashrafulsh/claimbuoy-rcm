package io.claimbuoy.billing;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.testkit.EventContract;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class EncounterIT {

  private static final String VISITS = AuthOffice.ROOT + "encounters";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private AuthOffice clinic;
  private Api coder;

  @BeforeEach
  void openAnOffice() {
    clinic = new AuthOffice(database, transactions, port, "NONE");
    coder = new Api(port, clinic.office.with("CODER").token());
    clinic.listDiagnoses();
  }

  @Test
  void aVisitIsWrittenChangedAndMadeFinal() {
    UUID visit = opened(line("ZZ101", 1, 15_000));
    Map<String, Object> more = content(line("ZZ101", 1, 15_000), line("ZZ102", 2, 5_050));
    assertThat(put(visit, more).status()).isEqualTo(200);

    Answer done = act(coder, visit, "finalize", "");

    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    JsonNode shown = coder.get(VISITS + "/" + visit).body();
    assertThat(shown.path("state").asString()).isEqualTo("FINALIZED");
    assertThat(shown.path("coverageId").asString()).isEqualTo(clinic.coverage.toString());
    assertThat(shown.path("selfPay").asBoolean()).isFalse();
    assertThat(shown.path("lines").size()).isEqualTo(2);
    assertThat(shown.path("lines").path(1).path("chargeCents").asLong()).isEqualTo(5_050);
    assertThat(shown.path("lastName").asString()).isEqualTo("Testerson");
    assertThat(events()).containsExactly("EncounterFinalized");
  }

  @Test
  void finalLinesCannotChange() {
    UUID visit = finished(line("ZZ101", 1, 15_000));

    assertThat(put(visit, content(line("ZZ101", 1, 1))).problem()).isEqualTo("encounter-final");
    for (String sql :
        List.of(
            "update charge_line set charge_cents = 1",
            "delete from charge_line",
            "delete from encounter_diagnosis",
            "insert into charge_line (tenant_id, practice_id, encounter_id, line_no, code, units,"
                + " charge_cents) select tenant_id, practice_id, id, 9, 'ZZ101', 1, 1 from encounter",
            "update encounter set state = 'OPEN', finalized_at = null",
            "update encounter set service_date = service_date - 1",
            "update encounter set finalized_at = now()")) {
      assertThatThrownBy(() -> clinic.change(sql)).as(sql).hasMessageContaining("final");
    }
    assertThatThrownBy(() -> clinic.change("delete from encounter"))
        .hasMessageContaining("permission denied");
  }

  @Test
  void finalizeTwiceOneEvent() {
    UUID visit = opened(line("ZZ101", 1, 15_000));
    String tag = coder.get(VISITS + "/" + visit).tag();

    List<Integer> answers =
        Api.together(
            4,
            () ->
                coder
                    .send("POST", VISITS + "/" + visit + "/finalize", "", "If-Match", tag)
                    .status());

    assertThat(answers).filteredOn(status -> status == 200).hasSize(1);
    assertThat(answers)
        .filteredOn(status -> status != 200)
        .allMatch(one -> one == 409 || one == 412);
    assertThat(events()).containsExactly("EncounterFinalized");
  }

  @Test
  void finalizeTwiceWithAnAuthorizationTakesItsUnitsOnce() {
    UUID authorization = clinic.approved(3);
    UUID visit = opened(line("ZZ301", 1, 15_000));
    String tag = coder.get(VISITS + "/" + visit).tag();

    List<Integer> answers =
        Api.together(
            6,
            () ->
                coder
                    .send("POST", VISITS + "/" + visit + "/finalize", "", "If-Match", tag)
                    .status());

    assertThat(answers).filteredOn(status -> status == 200).hasSize(1);
    assertThat(answers).filteredOn(status -> status != 200).hasSize(5).containsOnly(412);
    assertThat(clinic.row(authorization)).isEqualTo("APPROVED ZZA1 3 1");
    assertThat(events()).containsExactly("EncounterFinalized");
  }

  @Test
  void theTrailTellsWhatChangedAndNoFreeText() {
    priceList("ZZ101", 7_500);
    UUID visit = opened(line("ZZ101", 1, 7_000));
    Map<String, Object> next = content(line("ZZ101", 3, 22_500));
    next.put("diagnoses", List.of("ZZD02", "ZZD01"));
    next.put("placeOfService", "12");
    assertThat(put(visit, next).status()).isEqualTo(200);
    assertThat(act(coder, visit, "finalize", "").status()).isEqualTo(200);
    assertThat(
            act(clinic.manager, visit, "void", Map.of("reason", "Meant for Wobble Testerson"))
                .status())
        .isEqualTo(200);

    assertThat(trail("ENCOUNTER_ADDED").path("price_changed").asInt()).isEqualTo(1);
    JsonNode saved = trail("ENCOUNTER_CHANGED");
    assertThat(saved.path("price_changed").asInt()).isZero();
    assertThat(saved.path("diagnoses").toString()).contains("ZZD01", "ZZD02 ZZD01");
    assertThat(saved.path("units").path("old").asString()).isEqualTo("1");
    assertThat(saved.path("units").path("new").asString()).isEqualTo("3");
    assertThat(saved.path("place").path("new").asString()).isEqualTo("12");
    assertThat(trail("ENCOUNTER_VOIDED").path("reason").asString()).isEqualTo("given");
  }

  @Test
  void aVisitCannotBeMadeFinalInTheFuture() {
    opened(line("ZZ101", 1, 15_000));

    assertThatThrownBy(
            () ->
                clinic.change(
                    "update encounter set state = 'FINALIZED', self_pay = true,"
                        + " finalized_at = now() + interval '1 day'"))
        .hasMessageContaining("future");
  }

  @Test
  void aPageMarkFarOutsideTheCalendarIsRefused() {
    String mark =
        Base64.getUrlEncoder()
            .encodeToString(("+999999999-12-30 " + UUID.randomUUID()).getBytes(UTF_8));

    Answer refused =
        coder.get(VISITS + "?practiceId=" + clinic.practice + "&tab=ALL&cursor=" + mark);

    assertThat(refused.status()).isEqualTo(400);
    assertThat(refused.problem()).isEqualTo("cursor-invalid");
  }

  @Test
  void voidGivesUnitsBack() {
    UUID authorization = clinic.approved(3);
    UUID visit = finished(line("ZZ301", 2, 15_000), line("ZZ301", 1, 15_000));
    assertThat(clinic.row(authorization)).isEqualTo("USED_UP ZZA1 3 3");

    Answer taken = act(coder, visit, "void", Map.of("reason", "Wrong patient"));

    assertThat(taken.status()).as("%s", taken.body()).isEqualTo(200);
    assertThat(taken.body().path("state").asString()).isEqualTo("VOIDED");
    assertThat(clinic.row(authorization)).isEqualTo("APPROVED ZZA1 3 0");
    assertThat(events()).containsExactly("EncounterFinalized", "EncounterVoided");
    assertThat(act(coder, visit, "void", Map.of("reason", "Again")).problem())
        .isEqualTo("encounter-not-final");
  }

  @Test
  void twoVisitsCannotUseTheSameUnits() {
    UUID authorization = clinic.approved(1);
    List<UUID> visits = List.of(opened(line("ZZ301", 1, 100)), opened(line("ZZ301", 1, 100)));
    var place = new AtomicInteger();

    var done =
        Api.together(
            2, () -> act(coder, visits.get(place.getAndIncrement()), "finalize", "").status());

    assertThat(done).containsExactly(200, 200);
    assertThat(clinic.row(authorization)).isEqualTo("USED_UP ZZA1 1 1");
    assertThat(
            visits.stream()
                .map(one -> coder.get(VISITS + "/" + one).body())
                .map(one -> one.path("lines").path(0).path("authorized").asBoolean()))
        .containsExactlyInAnyOrder(true, false);
  }

  @Test
  void aVisitWithMoneyStaysFinal() {
    UUID visit = finished(line("ZZ301", 1, 15_000));
    StubExchange.LOCAL.booked(visit, "REMITTANCE", "WRITE_OFF");

    Answer refused = act(coder, visit, "void", Map.of("reason", "Wrong patient"));

    assertThat(refused.status()).isEqualTo(409);
    assertThat(refused.problem()).isEqualTo("visit-has-money");
    assertThat(refused.body().path("detail").asString()).contains("remittance, write off");
    assertThat(events()).containsExactly("EncounterFinalized");
  }

  @Test
  void withoutAnAnswerOfTheJournalNothingIsTakenBack() {
    UUID visit = finished(line("ZZ301", 1, 15_000));
    StubExchange.LOCAL.journalIsAwayFor(visit);

    assertThat(act(coder, visit, "void", Map.of("reason", " ")).status()).isEqualTo(422);
    Answer refused = act(coder, visit, "void", Map.of("reason", "Wrong patient"));

    assertThat(refused.status()).isEqualTo(503);
    assertThat(refused.problem()).isEqualTo("journal-unavailable");
    assertThat(events()).containsExactly("EncounterFinalized");
  }

  @Test
  void moneyThatCameBeforeTheSecondPersonAgreedIsSeen() {
    UUID visit = finishedYesterday();
    act(clinic.manager, visit, "void", Map.of("reason", "Billed twice"));
    StubExchange.LOCAL.booked(visit, "PATIENT_PAYMENT");
    Api second = new Api(port, clinic.office.worker(List.of("BILLING_MANAGER"), true).token());

    assertThat(act(second, visit, "void/approve", "").problem()).isEqualTo("visit-has-money");
    assertThat(events()).isEmpty();
  }

  @Test
  void voidNextDayNeedsSecondPerson() {
    UUID visit = finishedYesterday();
    assertThatThrownBy(
            () ->
                clinic.change(
                    "update encounter set state = 'VOIDED', voided_at = now(), void_reason = 'x',"
                        + " void_requested_by = uuidv7()"))
        .hasMessageContaining("second person");

    Answer asked = act(clinic.manager, visit, "void", Map.of("reason", "Billed twice"));

    assertThat(asked.body().path("state").asString()).isEqualTo("FINALIZED");
    assertThat(asked.body().path("voidAsked").asBoolean()).isTrue();
    assertThat(act(clinic.manager, visit, "void", Map.of("reason", "x")).problem())
        .isEqualTo("void-asked");
    assertThat(act(clinic.manager, visit, "void/approve", "").problem())
        .isEqualTo("second-person-needed");
    assertThat(act(coder, visit, "void/approve", "").status()).isEqualTo(403);
    assertThatThrownBy(
            () ->
                clinic.change(
                    "update encounter set state = 'VOIDED', voided_at = now(),"
                        + " void_approved_by = void_requested_by"))
        .hasMessageContaining("another_person");
    Api second = new Api(port, clinic.office.worker(List.of("BILLING_MANAGER"), true).token());
    Answer agreed = act(second, visit, "void/approve", "");
    assertThat(agreed.status()).as("%s", agreed.body()).isEqualTo(200);
    assertThat(agreed.body().path("state").asString()).isEqualTo("VOIDED");
    assertThat(events()).containsExactly("EncounterVoided");
  }

  @Test
  void whatIsMissingForAFinalVisitIsNamed() {
    Map<String, Object> visit = content(line("ZZ999", 1, 100));
    visit.put("diagnoses", List.of("ZZD99"));
    visit.put("serviceDate", clinic.today.plusDays(1).toString());
    UUID added = added(visit);

    Answer refused = act(coder, added, "finalize", "");

    assertThat(refused.status()).isEqualTo(422);
    assertThat(pointers(refused))
        .containsExactlyInAnyOrder("#/lines/0/code", "#/diagnoses/0", "#/serviceDate");
  }

  @Test
  void faultsOfANewVisitPointIntoItsContent() {
    Map<String, Object> wrong = content(line("ZZ101", 0, 100));
    wrong.put("providerId", UUID.randomUUID());

    Answer refused = coder.post(VISITS, visit(wrong));

    assertThat(refused.status()).isEqualTo(422);
    assertThat(pointers(refused))
        .containsExactlyInAnyOrder("#/content/providerId", "#/content/lines/0/units");
    assertThat(coder.post(VISITS, Map.of()).status()).isEqualTo(422);
  }

  @Test
  void aPatientWithoutCoverageOnThatDayPays() {
    Map<String, Object> early = content(line("ZZ101", 1, 100));
    clinic.change("update coverage set effective = daterange(current_date + 5, null)");
    UUID visit = added(early);

    assertThat(act(coder, visit, "finalize", "").status()).isEqualTo(200);

    JsonNode shown = coder.get(VISITS + "/" + visit).body();
    assertThat(shown.path("selfPay").asBoolean()).isTrue();
    assertThat(shown.path("coverageId").isMissingNode() || shown.path("coverageId").isNull())
        .isTrue();
  }

  @Test
  void aLateChargeBelongsToAFinalVisitOfThePatient() {
    UUID first = opened(line("ZZ101", 1, 100));
    Map<String, Object> late = visit(content(line("ZZ102", 1, 100)));
    late.put("parentId", first);
    assertThat(pointers(coder.post(VISITS, late))).containsExactly("#/parentId");

    assertThat(act(coder, first, "finalize", "").status()).isEqualTo(200);

    Answer added = coder.post(VISITS, late);
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    assertThat(coder.get(VISITS + "/" + added.id()).body().path("parentId").asString())
        .isEqualTo(first.toString());
  }

  @Test
  void aChargeThatDiffersFromThePriceListIsMarked() {
    priceList("ZZ101", 7_500);
    UUID visit = opened(line("ZZ101", 2, 15_000), line("ZZ101", 1, 7_000), line("ZZ102", 1, 7_000));

    JsonNode lines = coder.get(VISITS + "/" + visit).body().path("lines");

    assertThat(lines.valueStream().map(one -> one.path("priceChanged").asBoolean()))
        .containsExactly(false, true, false);
    assertThat(lines.path(0).path("listedCents").asLong()).isEqualTo(15_000);
    assertThat(lines.path(1).path("listedCents").asLong()).isEqualTo(7_500);
    assertThat(lines.path(2).has("listedCents")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"ALL", "OPEN", "FINAL_TODAY", "VOID_ASKED"})
  void theListIsSortedAndReadInPages(String tab) {
    UUID open = opened(line("ZZ101", 1, 100));
    UUID last = finished(line("ZZ101", 1, 100), line("ZZ102", 1, 50));

    JsonNode page = page(tab, "");

    List<UUID> wanted =
        switch (tab) {
          case "ALL" -> List.of(last, open);
          case "OPEN" -> List.of(open);
          case "FINAL_TODAY" -> List.of(last);
          default -> List.of();
        };
    assertThat(ids(page)).isEqualTo(wanted);
    if (tab.equals("ALL")) {
      assertThat(page.path("items").path(0).path("chargeCents").asLong()).isEqualTo(150);
      JsonNode one = page(tab, "&limit=1");
      assertThat(ids(one)).containsExactly(last);
      assertThat(ids(page(tab, "&limit=1&cursor=" + one.path("next").asString())))
          .containsExactly(open);
    }
  }

  @Test
  void notesTellWhatIsMissingAndStoreNothing() {
    clinic.listEdits();
    Map<String, Object> content =
        content(line("ZZ101", 3, 0), line("ZZ102", 1, 100), line("ZZ301", 1, 100));

    Answer notes =
        coder.send(
            "POST", VISITS + "/notes", Map.of("patientId", clinic.patient, "content", content));

    assertThat(notes.status()).as("%s", notes.body()).isEqualTo(200);
    assertThat(
            notes
                .body()
                .path("notes")
                .valueStream()
                .map(one -> one.path("place").asInt() + " " + one.path("kind").asString()))
        .containsExactly(
            "0 NOTHING_CHARGED",
            "0 TOO_MANY_UNITS",
            "1 MODIFIER_NEEDED",
            "2 AUTHORIZATION_MISSING");
    assertThat(notes.body().path("payerName").asString()).isNotEmpty();
    assertThat(clinic.office.count("encounter")).isZero();
  }

  @Test
  void theCodesOfAProviderComeMostUsedFirst() {
    finished(line("ZZ102", 1, 100), line("ZZ102", 1, 100), line("ZZ101", 1, 100));
    opened(line("ZZ103", 1, 100));

    Answer often = coder.get(VISITS + "/often?providerId=" + clinic.provider);

    assertThat(often.body().path("items").findValuesAsString("code"))
        .containsExactly("ZZ102", "ZZ101");
  }

  @Test
  void twoCodersOnOneVisitDoNotOverwriteEachOther() {
    UUID visit = opened(line("ZZ101", 1, 100));
    String tag = coder.get(VISITS + "/" + visit).tag();
    assertThat(put(visit, content(line("ZZ102", 1, 100))).status()).isEqualTo(200);

    Answer late =
        coder.send("PUT", VISITS + "/" + visit, content(line("ZZ103", 1, 100)), "If-Match", tag);

    assertThat(late.status()).isEqualTo(412);
  }

  private void priceList(String code, long cents) {
    clinic.change(
        "with list as (insert into fee_schedule (tenant_id, practice_id, name, version, effective,"
            + " status) select tenant_id, id, 'CHARGEMASTER', 'v1', '[2020-01-01,)', 'CHECKED'"
            + " from practice returning tenant_id, id)"
            + " insert into fee_schedule_line (tenant_id, fee_schedule_id, code, amount_cents)"
            + " select tenant_id, id, '%s', %d from list".formatted(code, cents));
  }

  private JsonNode trail(String action) {
    return clinic.office.inside(
        () ->
            JsonMapper.shared()
                .readTree(
                    database
                        .sql("select detail::text from audit_log where action = :action")
                        .param("action", action)
                        .query(String.class)
                        .single()));
  }

  private UUID finishedYesterday() {
    UUID visit = opened(line("ZZ101", 1, 15_000));
    clinic.change(
        "update encounter set state = 'FINALIZED', finalized_at = now() - interval '26 hours',"
            + " self_pay = true");
    return visit;
  }

  private UUID finished(Object... lines) {
    UUID visit = opened(lines);
    Answer done = act(coder, visit, "finalize", "");
    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
    return visit;
  }

  private UUID opened(Object... lines) {
    return added(content(lines));
  }

  private UUID added(Map<String, Object> content) {
    Answer added = coder.post(VISITS, visit(content));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    return added.id();
  }

  private Map<String, Object> visit(Map<String, Object> content) {
    return new HashMap<>(
        Map.of("practiceId", clinic.practice, "patientId", clinic.patient, "content", content));
  }

  private Map<String, Object> content(Object... lines) {
    LocalDate day = clinic.today;
    return new HashMap<>(
        Map.of(
            "providerId",
            clinic.provider,
            "serviceDate",
            day.toString(),
            "placeOfService",
            "11",
            "diagnoses",
            List.of("ZZD01"),
            "lines",
            List.of(lines)));
  }

  private static Map<String, Object> line(String code, int units, long cents) {
    return Map.of(
        "code",
        code,
        "modifiers",
        List.of(),
        "units",
        units,
        "chargeCents",
        cents,
        "pointers",
        List.of(1));
  }

  private Answer put(UUID visit, Object content) {
    String address = VISITS + "/" + visit;
    return coder.send("PUT", address, content, "If-Match", coder.get(address).tag());
  }

  private static Answer act(Api who, UUID visit, String what, Object body) {
    String address = VISITS + "/" + visit;
    return who.send("POST", address + "/" + what, body, "If-Match", who.get(address).tag());
  }

  private JsonNode page(String tab, String more) {
    Answer page = coder.get(VISITS + "?practiceId=" + clinic.practice + "&tab=" + tab + more);
    assertThat(page.status()).as("%s", page.body()).isEqualTo(200);
    return page.body();
  }

  private static List<UUID> ids(JsonNode page) {
    return page.path("items")
        .valueStream()
        .map(one -> UUID.fromString(one.path("id").asString()))
        .toList();
  }

  private static List<String> pointers(Answer refused) {
    return refused
        .body()
        .path("errors")
        .valueStream()
        .map(one -> one.path("pointer").asString())
        .toList();
  }

  private List<String> events() {
    List<JsonNode> sent =
        clinic.office.inside(
            () ->
                database
                    .sql(
                        """
                        select payload::text from outbox
                         where destination = 'cb.billing.encounter.v1' order by seq
                        """)
                    .query((row, number) -> JsonMapper.shared().readTree(row.getString(1)))
                    .list());
    assertThat(sent)
        .allSatisfy(
            one ->
                assertThat(EventContract.faults("cb.billing.encounter.v1", one.toString()))
                    .isEmpty());
    return sent.stream().map(one -> one.path("eventType").asString()).toList();
  }
}
