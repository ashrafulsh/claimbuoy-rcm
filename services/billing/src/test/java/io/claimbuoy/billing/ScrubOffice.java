package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

final class ScrubOffice {

  static final String VISITS = AuthOffice.ROOT + "encounters";
  static final String SETS = AuthOffice.ROOT + "rule-sets";

  final AuthOffice clinic;
  final Api coder;
  final Api manager;
  private final JdbcClient database;
  private final RuleSets rules;

  ScrubOffice(
      JdbcClient database, PlatformTransactionManager transactions, int port, RuleSets rules) {
    this.database = database;
    this.rules = rules;
    this.clinic = new AuthOffice(database, transactions, port, "FHIR");
    this.coder = new Api(port, clinic.office.with("CODER").token());
    this.manager = clinic.manager;
    clinic.listDiagnoses();
    clinic.change(
        """
        insert into eligibility_check
          (tenant_id, practice_id, coverage_id, coverage_version, service_type, on_date, state,
           source, requested_at, answered_at)
        select tenant_id, practice_id, id, 0, '30', current_date, 'ACTIVE', 'BATCH', now(), now()
          from coverage
        """);
  }

  static Map<String, Object> line(String code, int units) {
    return new HashMap<>(
        Map.of(
            "code",
            code,
            "modifiers",
            List.of(),
            "units",
            units,
            "chargeCents",
            15_000,
            "pointers",
            List.of(1)));
  }

  Map<String, Object> content(Object... lines) {
    return new HashMap<>(
        Map.of(
            "providerId",
            clinic.provider,
            "serviceDate",
            clinic.today.toString(),
            "placeOfService",
            "11",
            "diagnoses",
            List.of("ZZD01"),
            "lines",
            List.of(lines)));
  }

  UUID opened(Object... lines) {
    return added(content(lines));
  }

  UUID added(Map<String, Object> content) {
    Answer added =
        coder.post(
            VISITS,
            Map.of("practiceId", clinic.practice, "patientId", clinic.patient, "content", content));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    return added.id();
  }

  UUID finished(Object... lines) {
    UUID visit = opened(lines);
    finish(visit);
    return visit;
  }

  void save(UUID visit, Object... lines) {
    String address = VISITS + "/" + visit;
    Answer saved = coder.send("PUT", address, content(lines), "If-Match", coder.get(address).tag());
    assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
  }

  void finish(UUID visit) {
    Answer done = act(VISITS + "/" + visit, "finalize", "");
    assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
  }

  private Answer act(String address, String what, Object body) {
    return coder.send("POST", address + "/" + what, body, "If-Match", coder.get(address).tag());
  }

  JsonNode checked(UUID visit) {
    Answer run = coder.send("POST", VISITS + "/" + visit + "/scrub", "");
    assertThat(run.status()).as("%s", run.body()).isEqualTo(200);
    return run.body();
  }

  JsonNode latest(UUID visit) {
    Answer run = coder.get(VISITS + "/" + visit + "/scrub");
    assertThat(run.status()).as("%s", run.body()).isEqualTo(200);
    return run.body();
  }

  static List<String> codes(JsonNode run) {
    return run.path("findings").valueStream().map(one -> one.path("code").asString()).toList();
  }

  Answer override(Api who, JsonNode finding, String reason) {
    return who.send(
        "POST",
        AuthOffice.ROOT + "scrub-findings/" + finding.path("id").asString() + "/override",
        Map.of("reason", reason));
  }

  JsonNode newestSet() {
    return manager.get(SETS).body().path("items").path(0);
  }

  UUID draft() {
    Answer copied = manager.post(SETS, Map.of("fromId", newestSet().path("id").asString()));
    assertThat(copied.status()).as("%s", copied.body()).isEqualTo(201);
    return UUID.fromString(copied.body().path("head").path("id").asString());
  }

  Answer set(UUID id) {
    return manager.get(SETS + "/" + id);
  }

  Answer addRule(UUID set, Object rule) {
    return manager.send(
        "POST",
        SETS + "/" + set + "/rules",
        rule,
        "If-Match",
        set(set).tag(),
        "Idempotency-Key",
        UUID.randomUUID().toString());
  }

  static Map<String, Object> rule(String code, Object condition) {
    return new HashMap<>(
        Map.of(
            "code",
            code,
            "name",
            "Rule " + code,
            "severity",
            "ERROR",
            "condition",
            condition,
            "message",
            "Seen by " + code,
            "fix",
            "Do it",
            "target",
            "LINE"));
  }

  void tested(UUID set) {
    Answer begun =
        manager.send(
            "POST",
            SETS + "/" + set + "/test-run",
            "",
            "If-Match",
            set(set).tag(),
            "Idempotency-Key",
            UUID.randomUUID().toString());
    assertThat(begun.status()).as("%s", begun.body()).isEqualTo(202);
    test(begun.id());
  }

  void test(UUID run) {
    TenantContext.run(TenantScope.wholeTenant(clinic.office.tenant), () -> rules.test(run));
  }

  Answer publish(UUID set, Object wanted) {
    return manager.send("POST", SETS + "/" + set + "/publish", wanted, "If-Match", set(set).tag());
  }

  <T> T ask(String sql, Class<T> type) {
    return clinic.office.inside(() -> database.sql(sql).query(type).single());
  }
}
