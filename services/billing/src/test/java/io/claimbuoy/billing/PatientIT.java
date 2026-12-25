package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.platform.crypto.SealedPayload;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class PatientIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final String PATIENTS = ROOT + "patients";
  private static final String TOPIC = "cb.billing.patient.v1";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private MeterRegistry metrics;
  @Autowired private SealedPayload sealed;

  private Office office;
  private Api api;
  private UUID practice;
  private UUID payer;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    practice = office.practice("QFP");
    api = new Api(port, office.with("FRONT_DESK").token());
    payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
  }

  @Test
  void sensitiveColumnsAreCipherText() {
    Map<String, Object> details = details("Wobble", "Testerson", "1980-02-29");
    details.put("address", address());
    details.put("phone", "5555550100");
    details.put("email", "wobble@example.test");
    details.put("guarantor", Map.of("firstName", "Greta", "lastName", "Guarantorson"));
    Map<String, Object> child = coverage(1, "2026-01-01", null);
    child.put("relationship", "CHILD");
    child.put("subscriber", details("Sven", "Subscriberson", "1951-03-04"));

    Answer added = add(details, "twin of Wobble Testerson", child);
    look(Map.of("memberId", "ZZM0000001"));

    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    List<String> tables =
        office.inside(
            () ->
                database
                    .sql(
                        """
                        select table_name from information_schema.tables
                         where table_schema = 'public' and table_type = 'BASE TABLE'
                        """)
                    .query(String.class)
                    .list());
    assertThat(tables).contains("patient", "coverage", "audit_log", "outbox", "idempotency_key");
    for (String table : tables) {
      String dump =
          office.inside(
              () ->
                  database
                      .sql(
                          "select coalesce(string_agg(to_jsonb(t)::text, ' '), '') from %s t"
                              .formatted(table))
                      .query(String.class)
                      .single());
      for (String secret :
          List.of(
              "Testerson",
              "Wobble",
              "ZZM0000001",
              "1980-02-29",
              "Subscriberson",
              "Guarantorson",
              "Demoville",
              "5555550100",
              "wobble@example.test")) {
        assertThat(dump)
            .as(table)
            .doesNotContainIgnoringCase(secret)
            .doesNotContain(
                hex(secret.getBytes(StandardCharsets.UTF_8)),
                hex(secret.getBytes(StandardCharsets.UTF_16LE)),
                hex(secret.getBytes(StandardCharsets.UTF_16BE)),
                Base64.getEncoder()
                    .withoutPadding()
                    .encodeToString(secret.getBytes(StandardCharsets.UTF_8)));
      }
    }
  }

  @Test
  void aPatientIsReadAsItWasWritten() {
    Map<String, Object> details = details("Zoë-Ann", "O'Brien von Ñu", "2000-02-29");
    details.put("address", address());
    Answer added = add(details, null);

    Answer read = api.get(PATIENTS + "/" + added.id());

    assertThat(added.body().path("number").asString()).isEqualTo("P00000001");
    assertThat(added.body().toString()).doesNotContain("Brien");
    assertThat(read.body().path("details")).isEqualTo(JsonMapper.shared().valueToTree(details));
    assertThat(read.tag()).isEqualTo("\"0\"");
    assertThat(
            add(details("Pim", "Samplewick", "1990-01-01"), null).body().path("number").asString())
        .isEqualTo("P00000002");
  }

  @Test
  void numbersAreGivenOnceWhenManyRegisterAtOnce() {
    List<Answer> added =
        Api.together(
            8,
            () ->
                add(
                    details(
                        "Ann",
                        "Demo" + "abcdefgh".charAt((int) (Thread.currentThread().threadId() % 8)),
                        "1990-01-01"),
                    "a test"));

    assertThat(added).extracting(Answer::status).containsOnly(201);
    assertThat(added)
        .extracting(one -> one.body().path("number").asString())
        .doesNotHaveDuplicates()
        .contains("P00000001", "P00000008");
  }

  @Test
  void warnsOnNameAndBirthDate() {
    double before = metrics.counter("cb.patient.duplicate.warned").count();
    add(details("Wobble", "Testerson", "1980-02-29"), null);

    Answer again = add(details("Bob", " Testerson".strip().toUpperCase(), "1980-02-29"), null);

    assertThat(again.problem()).isEqualTo("possible-duplicate");
    assertThat(again.body().path("errors").findValuesAsString("detail"))
        .containsExactly("P00000001, W. T. born 1980.");
    assertThat(again.body().toString()).doesNotContain("Testerson", "Wobble", "02-29");
    assertThat(metrics.counter("cb.patient.duplicate.warned").count()).isEqualTo(before + 1);
    assertThat(office.count("patient")).isEqualTo(1);
    assertThat(trail("PATIENT_LOOKED_UP")).contains("registration");
    Answer anyway = add(details("Bob", "Testerson", "1980-02-29"), "father and son");
    assertThat(anyway.status()).isEqualTo(201);
    assertThat(trail("PATIENT_ADDED")).contains("given").doesNotContain("father and son");
    assertThat(api.get(PATIENTS + "/" + anyway.id()).body().path("registeredBecause").asString())
        .isEqualTo("father and son");
    assertThat(add(details("Bob", "Testerson", "1980-03-01"), null).status()).isEqualTo(201);
  }

  @Test
  void oneApostropheIsAsGoodAsAnother() {
    add(details("Quilla", "O\u2019Sample", "1980-02-29"), null);

    assertThat(add(details("Quilla", "O'Sample", "1980-02-29"), null).problem())
        .isEqualTo("possible-duplicate");
    assertThat(look(Map.of("lastName", "O'Sample", "birthDate", "1980-02-29"))).hasSize(1);
  }

  @Test
  void aPlaceIsTakenOnceAtRegistration() {
    Answer refused =
        add(
            details("Wobble", "Testerson", "1980-02-29"),
            null,
            coverage(1, "2026-01-01", null),
            coverage(1, "2026-06-01", null));

    assertThat(refused.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/coverages/1/order");
  }

  @Test
  void warnsOnTheSameMemberOfAPayer() {
    add(details("Wobble", "Testerson", "1980-02-29"), null, coverage(1, "2026-01-01", null));

    assertThat(
            add(details("Else", "Somebody", "1990-01-01"), null, coverage(1, "2026-01-01", null))
                .problem())
        .isEqualTo("possible-duplicate");
  }

  @Test
  void notAcrossPractices() {
    Map<String, Object> person = details("Wobble", "Testerson", "1980-02-29");
    add(person, null, coverage(1, "2026-01-01", null));
    UUID other = office.practice("MGO");
    Map<String, Object> elsewhere =
        Map.of(
            "practiceId",
            other,
            "details",
            person,
            "coverages",
            List.of(coverage(1, "2026-01-01", null)));

    Answer added = api.post(PATIENTS, elsewhere);

    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    Api neighbour = api.as(office.worker(List.of("FRONT_DESK"), false, practice).token());
    assertThat(neighbour.get(PATIENTS + "/" + added.id()).status()).isEqualTo(404);
    assertThat(neighbour.get(PATIENTS + "/" + added.id() + "/coverages").status()).isEqualTo(404);
    assertThat(neighbour.post(PATIENTS, elsewhere).status()).isEqualTo(422);
    assertThat(look(Map.of("lastName", "Testerson", "birthDate", "1980-02-29"))).hasSize(2);
    assertThat(look(neighbour, Map.of("memberId", "ZZM0000001")))
        .containsExactly("P00000001 Wobble Testerson 1980");
    Office stranger = new Office(database, transactions);
    assertThat(look(api.as(stranger.with("FRONT_DESK").token()), Map.of("memberId", "ZZM0000001")))
        .isEmpty();
  }

  @Test
  void aPatientIsFoundByOneExactThing() {
    add(details("Wobble", "Testerson", "1980-02-29"), null, coverage(1, "2026-01-01", null));
    String found = "P00000001 Wobble Testerson 1980";

    assertThat(look(Map.of("number", "P00000001"))).containsExactly(found);
    assertThat(look(Map.of("memberId", "ZZM0000001"))).containsExactly(found);
    assertThat(look(Map.of("lastName", "testerson", "birthDate", "1980-02-29")))
        .containsExactly(found);
    assertThat(look(Map.of("lastName", "Tester", "birthDate", "1980-02-29"))).isEmpty();
    assertThat(ask(api, Map.of()).status()).isEqualTo(422);
    assertThat(ask(api, Map.of("lastName", "Testerson")).status()).isEqualTo(422);
    assertThat(ask(api, Map.of("number", "P00000001", "memberId", "ZZM0000001")).status())
        .isEqualTo(422);
    assertThat(trail("PATIENT_LOOKED_UP")).contains("member id").doesNotContain("ZZM0000001");
  }

  @Test
  void everyLookIsRecorded() {
    UUID id = add(details("Wobble", "Testerson", "1980-02-29"), null).id();

    api.get(PATIENTS + "/" + id);
    api.get(PATIENTS + "/" + id + "/coverages");

    assertThat(trail("PATIENT_VIEWED")).contains(id.toString());
    assertThat(trail("COVERAGE_VIEWED")).contains(id.toString());
  }

  @Test
  void aChangeNeedsTheVersionThatWasRead() {
    Answer added = add(details("Wobble", "Testerson", "1980-02-29"), null);
    String address = PATIENTS + "/" + added.id();
    Map<String, Object> wanted =
        Map.of("details", details("Wobble", "Married", "1980-02-29"), "status", "INACTIVE");

    Answer changed = api.send("PUT", address, wanted, "If-Match", added.tag());

    assertThat(changed.status()).as("%s", changed.body()).isEqualTo(200);
    assertThat(changed.body().path("details").path("lastName").asString()).isEqualTo("Married");
    assertThat(api.send("PUT", address, wanted, "If-Match", added.tag()).status()).isEqualTo(412);
    assertThat(look(Map.of("lastName", "Married", "birthDate", "1980-02-29"))).hasSize(1);
    assertThat(trail("PATIENT_CHANGED"))
        .contains("person_name", "INACTIVE")
        .doesNotContain("Married", "Testerson");
  }

  @ParameterizedTest
  @CsvSource({
    "firstName, Wob*ble", "firstName, ''", "lastName, Tester~son", "lastName, ' Testerson'",
    "birthDate, 1850-01-01", "birthDate, 2199-01-01", "phone, 555-0100", "email, no address"
  })
  void strangeDetailsAreNamed(String field, String value) {
    Map<String, Object> details = details("Wobble", "Testerson", "1980-02-29");
    details.put(field, value);

    Answer refused = add(details, null);

    assertThat(refused.status()).isEqualTo(422);
    assertThat(refused.body().path("errors").findValuesAsString("pointer"))
        .containsExactly("#/details/" + field);
  }

  @ParameterizedTest
  @ValueSource(strings = {"X", "Ó", "Jean-Luc", "D’Arcy", "St. Clair"})
  void unusualNamesAreNames(String name) {
    assertThat(add(details(name, name, "1980-02-29"), null).status()).isEqualTo(201);
  }

  @Test
  void savedAndCleared() {
    Answer added = add(details("Wobble", "Testerson", "1980-02-29"), null);
    String address = PATIENTS + "/" + added.id() + "/estimate";

    Answer saved =
        api.send(
            "PUT",
            address,
            Map.of("amountCents", 12_050, "date", "2026-12-01"),
            "If-Match",
            added.tag());
    Answer half = api.send("PUT", address, Map.of("amountCents", 1), "If-Match", saved.tag());
    Answer zero =
        api.send(
            "PUT",
            address,
            Map.of("amountCents", 0, "date", "2026-12-01"),
            "If-Match",
            saved.tag());
    Answer cleared = api.send("PUT", address, Map.of(), "If-Match", saved.tag());

    assertThat(saved.body().path("estimateCents").asLong()).isEqualTo(12_050);
    assertThat(half.status()).isEqualTo(422);
    assertThat(zero.status()).isEqualTo(422);
    assertThat(cleared.status()).isEqualTo(200);
    assertThat(cleared.body().has("estimateCents")).isFalse();
    assertThat(trail("PATIENT_ESTIMATE_CHANGED")).contains("12050");
  }

  @Test
  void nameIsSealed() {
    UUID id =
        add(details("Wobble", "Testerson", "1980-02-29"), null, coverage(1, "2026-01-01", null))
            .id();

    List<String> events = events("payload::text");

    assertThat(events)
        .hasSize(2)
        .allSatisfy(event -> assertThat(EventContract.faults(TOPIC, event)).isEmpty());
    assertThat(String.join(" ", events)).doesNotContain("Testerson", "1980-02-29", "ZZM0000001");
    JsonNode patient = JsonMapper.shared().readTree(events.get(0)).path("payload");
    JsonNode coverage = JsonMapper.shared().readTree(events.get(1)).path("payload");
    assertThat(patient.path("birthYear").asInt()).isEqualTo(1980);
    JsonNode person =
        office.inside(() -> sealed.open("PatientChanged", id, patient.path("sealed").asString()));
    assertThat(person.path("lastName").asString()).isEqualTo("Testerson");
    assertThat(person.path("birthDate").asString()).isEqualTo("1980-02-29");
    JsonNode member =
        office.inside(
            () ->
                sealed.open(
                    "CoverageChanged",
                    UUID.fromString(coverage.path("coverageId").asString()),
                    coverage.path("sealed").asString()));
    assertThat(member.path("memberId").asString()).isEqualTo("ZZM0000001");
  }

  @Test
  void coverageEventKeepsPatientEvent() {
    UUID id = add(details("Wobble", "Testerson", "1980-02-29"), null).id();
    UUID coverage =
        api.post(PATIENTS + "/" + id + "/coverages", coverage(1, "2026-01-01", null)).id();

    assertThat(events("msg_key"))
        .containsExactly(office.tenant + ":" + id, office.tenant + ":" + coverage);
  }

  @Test
  void onlyTheLedgerReadsWhereAStatementGoes() {
    Map<String, Object> details = details("Little", "Testerson", "2020-02-29");
    details.put("guarantor", Map.of("firstName", "Greta", "lastName", "Testerson"));
    details.put("address", address());
    UUID id = add(details, null).id();
    String path = "/internal/v1/patients/" + id + "/statement-address";

    Answer read =
        api.as(SignedTokens.LOCAL.service("ledger"))
            .send("GET", path, "", "X-CB-Tenant", office.tenant.toString());

    assertThat(read.status()).as("%s", read.body()).isEqualTo(200);
    assertThat(read.body().path("name").path("firstName").asString()).isEqualTo("Greta");
    assertThat(read.body().path("address").path("city").asString()).isEqualTo("Demoville");
    assertThat(
            api.as(SignedTokens.LOCAL.service("insight"))
                .send("GET", path, "", "X-CB-Tenant", office.tenant.toString())
                .status())
        .isEqualTo(403);
  }

  private Answer add(Map<String, Object> details, String because, Object... coverages) {
    Map<String, Object> wanted =
        new HashMap<>(
            Map.of("practiceId", practice, "details", details, "coverages", List.of(coverages)));
    if (because != null) {
      wanted.put("anywayBecause", because);
    }
    return api.post(PATIENTS, wanted);
  }

  static Map<String, Object> details(String first, String last, String born) {
    return new HashMap<>(
        Map.of("firstName", first, "lastName", last, "birthDate", born, "sex", "U"));
  }

  private static Map<String, Object> address() {
    return Map.of(
        "line1", "1 Invented Road", "city", "Demoville", "state", "ZZ", "postalCode", "00000");
  }

  private Map<String, Object> coverage(int order, String first, String last) {
    return CoverageIT.coverage(payer, order, "ZZM0000001", first, last);
  }

  private Answer ask(Api who, Map<String, ?> question) {
    return who.send("POST", PATIENTS + "/lookup", question);
  }

  private List<String> look(Map<String, ?> question) {
    return look(api, question);
  }

  private List<String> look(Api who, Map<String, ?> question) {
    Answer found = ask(who, question);
    assertThat(found.status()).as("%s", found.body()).isEqualTo(200);
    return found
        .body()
        .path("items")
        .valueStream()
        .map(
            one ->
                String.join(
                    " ",
                    one.path("number").asString(),
                    one.path("firstName").asString(),
                    one.path("lastName").asString(),
                    one.path("birthYear").asString()))
        .toList();
  }

  private String trail(String action) {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select coalesce(string_agg(concat(entity_id, ' ', detail), ' '), '')
                      from audit_log where action = :action
                    """)
                .param("action", action)
                .query(String.class)
                .single());
  }

  private List<String> events(String column) {
    return office.inside(
        () ->
            database
                .sql("select %s from outbox where destination = ? order by seq".formatted(column))
                .param(TOPIC)
                .query(String.class)
                .list());
  }

  private static String hex(byte[] text) {
    return java.util.HexFormat.of().formatHex(text);
  }
}
