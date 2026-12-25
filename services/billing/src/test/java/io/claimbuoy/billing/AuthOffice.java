package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.EventContract;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

final class AuthOffice {

  static final String ROOT = "/api/billing/v1/";
  static final String AUTHS = ROOT + "prior-auths";

  private final JdbcClient database;
  final Office office;
  final Api desk;
  final Api manager;
  final UUID practice;
  final UUID provider;
  final UUID patient;
  final UUID coverage;
  final String member =
      "ZZM" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
  final LocalDate today = LocalDate.now(ZoneId.of("America/Chicago"));

  AuthOffice(JdbcClient database, PlatformTransactionManager transactions, int port, String route) {
    this.database = database;
    this.office = new Office(database, transactions);
    this.desk = new Api(port, office.with("FRONT_DESK").token());
    this.manager = new Api(port, office.with("BILLING_MANAGER").token());
    this.practice = office.practice("QFP");
    UUID payer = manager.post(ROOT + "payers", PayerRuleIT.payer("ZZPAY03")).id();
    Map<String, Object> rule = PayerRuleIT.rule("2020-01-01", null, 90);
    rule.put("priorAuthRoute", route);
    rule.put("authRequiredFor", List.of("ZZ3*"));
    rule.put("authUrgentHours", 72);
    rule.put("authStandardDays", 7);
    String address = ROOT + "payers/" + payer;
    assertThat(
            manager
                .send(
                    "POST",
                    address + "/rules",
                    rule,
                    "If-Match",
                    manager.get(address).tag(),
                    "Idempotency-Key",
                    UUID.randomUUID().toString())
                .status())
        .isEqualTo(201);
    this.provider =
        new Api(port, office.with("TENANT_ADMIN").token())
            .post(ROOT + "providers", ProvidersIT.provider(practice, "9000000015"))
            .id();
    this.patient =
        desk.post(
                ROOT + "patients",
                Map.of(
                    "practiceId",
                    practice,
                    "details",
                    PatientIT.details("Wobble", "Testerson", "1980-02-29"),
                    "coverages",
                    List.of()))
            .id();
    this.coverage =
        desk.post(
                ROOT + "patients/" + patient + "/coverages",
                CoverageIT.coverage(payer, 1, member, "2020-01-01", null))
            .id();
    office.inside(
        () ->
            database
                .sql(
                    """
                    with load as (
                      insert into code_set
                        (tenant_id, kind, name, version, effective, source, licence_attested_by,
                         licence_attested_at, status)
                      values (:tenant, 'PROCEDURE', 'Demo', 'v1', '[2020-01-01,)', 'Invented',
                              'Test Person', now(), 'ACTIVE') returning id)
                    insert into code_entry (tenant_id, code_set_id, code, description, effective)
                    select :tenant, id, 'ZZ' || n, 'Demo', '[2020-01-01,)'
                      from load, generate_series(101, 399) n
                    """)
                .param("tenant", office.tenant)
                .update());
  }

  void listEdits() {
    for (String kind : List.of("UNIT_EDIT", "PAIR_EDIT")) {
      change(
          """
          insert into code_set
            (tenant_id, kind, name, version, effective, source, licence_attested_by,
             licence_attested_at, status)
          select tenant_id, '%s', name, version, effective, source, licence_attested_by,
                 licence_attested_at, status
            from code_set where kind = 'PROCEDURE'
          """
              .formatted(kind));
    }
    change(
        """
        insert into code_unit_edit (tenant_id, code_set_id, code, max_units, basis)
        select tenant_id, id, 'ZZ101', 2, 'LINE' from code_set where kind = 'UNIT_EDIT'
        """);
    change(
        """
        insert into code_pair_edit
          (tenant_id, code_set_id, column_one, column_two, effective, modifier_allowed)
        select tenant_id, id, 'ZZ101', 'ZZ102', '[2020-01-01,)', true
          from code_set where kind = 'PAIR_EDIT'
        """);
  }

  void listDiagnoses() {
    change(
        """
        with load as (
          insert into code_set
            (tenant_id, kind, name, version, effective, source, licence_attested_by,
             licence_attested_at, status)
          select tenant_id, 'DIAGNOSIS', name, version, effective, source, licence_attested_by,
                 licence_attested_at, status
            from code_set where kind = 'PROCEDURE' returning tenant_id, id)
        insert into code_entry (tenant_id, code_set_id, code, description, effective)
        select tenant_id, id, 'ZZD0' || n, 'Demo', '[2020-01-01,)' from load, generate_series(1, 9) n
        """);
  }

  Map<String, Object> wanted(Object... lines) {
    return new HashMap<>(
        Map.of(
            "coverageId",
            coverage,
            "providerId",
            provider,
            "urgency",
            "STANDARD",
            "lines",
            List.of(lines)));
  }

  Map<String, Object> line(String code, Object units) {
    return new HashMap<>(
        Map.of(
            "code",
            code,
            "units",
            units,
            "firstDay",
            today.toString(),
            "lastDay",
            today.plusDays(90).toString()));
  }

  Map<String, Object> decision(String state, String number, int units) {
    Map<String, Object> decision = new HashMap<>(Map.of("state", state));
    if (number != null) {
      decision.put("number", number);
      decision.put("lines", List.of(line("ZZ301", units)));
    }
    return decision;
  }

  UUID written(int units) {
    Answer added = desk.post(AUTHS, wanted(line("ZZ301", units)));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    return added.id();
  }

  UUID sent(int units) {
    UUID request = written(units);
    Answer sent = send(request);
    assertThat(sent.status()).as("%s", sent.body()).isEqualTo(202);
    return request;
  }

  UUID approved(int units) {
    UUID request = written(units);
    Answer answer = record(request, decision("APPROVED", "ZZA1", units));
    assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
    return request;
  }

  Answer send(UUID request) {
    return desk.send("POST", AUTHS + "/" + request + "/send", "");
  }

  Answer record(UUID request, Object said) {
    return desk.send(
        "POST",
        AUTHS + "/" + request + "/record",
        said,
        "If-Match",
        desk.get(AUTHS + "/" + request).tag());
  }

  void tell(List<EventReader> readers, Event... events) {
    office.inside(
        () -> {
          readers.stream()
              .filter(one -> one.name().equals("authorizations"))
              .findFirst()
              .orElseThrow()
              .apply(List.of(events));
          return null;
        });
  }

  Event answer(UUID request, String state, String number, Integer units) {
    Map<String, Object> said =
        new HashMap<>(
            Map.of(
                "authorizationId",
                request,
                "state",
                state,
                "texts",
                false,
                "lines",
                units == null
                    ? List.of()
                    : List.of(
                        units == 0 ? Map.of("code", "ZZ301", "units", 0) : line("ZZ301", units))));
    if (number != null) {
      said.put("number", number);
    }
    if (state.equals("FAILED")) {
      said.put("trouble", "REFUSED");
    }
    Event event =
        new Event(
            UUID.randomUUID(),
            "AuthorizationAnswered",
            1,
            Instant.now(),
            office.tenant,
            practice,
            request,
            "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01",
            JsonMapper.shared().valueToTree(said));
    assertThat(
            EventContract.faults("cb.edi.answer.v1", JsonMapper.shared().writeValueAsString(event)))
        .isEmpty();
    return event;
  }

  String row(UUID request) {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select concat_ws(' ', state, trouble, auth_number, approved_units, used_units)
                      from prior_auth join prior_auth_line line on prior_auth_id = prior_auth.id
                     where prior_auth.id = ? order by line.id limit 1
                    """)
                .param(request)
                .query(String.class)
                .single());
  }

  List<String> history(UUID request) {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select state || ' ' || counted from prior_auth_answer where prior_auth_id = ?
                     order by id
                    """)
                .param(request)
                .query(String.class)
                .list());
  }

  List<String> jobs() {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select concat_ws(' ', type, payload -> 'payload' ->> 'authorizationId',
                                     payload -> 'payload' ->> 'round', headers ->> 'priority')
                      from outbox where channel = 'RABBIT' and destination = 'cb.edi.inquiry'
                     order by seq
                    """)
                .query(String.class)
                .list());
  }

  void change(String sql) {
    office.inside(() -> database.sql(sql).update());
  }

  List<UUID> shown(String more) {
    Answer list = desk.get(AUTHS + "?practiceId=" + practice + more);
    assertThat(list.status()).as("%s", list.body()).isEqualTo(200);
    List<UUID> ids = new ArrayList<>();
    list.body().path("items").forEach(item -> ids.add(UUID.fromString(item.path("id").asString())));
    return ids;
  }
}
