package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.application.PriorAuths;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.State;
import io.claimbuoy.billing.domain.PriorAuth;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class RoundTripsIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final int AUDIT = 2;

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;
  @Autowired private SystemChecks checks;
  @Autowired private EligibilityChecks eligibility;
  @Autowired private PriorAuths authorizations;

  private record Filled(
      Office office,
      Worker clerk,
      UUID[] practices,
      Api admin,
      Api manager,
      UUID contract,
      UUID practice,
      UUID payer) {}

  @ParameterizedTest
  @CsvSource({
    "me, 2",
    "practices?limit=100, 2",
    "users?limit=100, 3",
    "providers?limit=100, 2",
    "payers?limit=100, 2",
    "adjustment-roles?limit=100, 2",
    "code-sets?limit=100, 2"
  })
  void readingManyRowsAsksAsOftenAsReadingOne(String path, int most) {
    assertSameCount(most, filled -> filled.admin().get(ROOT + path));
  }

  @ParameterizedTest
  @ValueSource(strings = {"contracts?limit=100", "fee-schedules?limit=100"})
  void readingManyContractsAsksAsOftenAsReadingOne(String path) {
    assertSameCount(2, filled -> filled.manager().get(ROOT + path));
  }

  @Test
  void personWithManyPracticesIsReadAsOneWithFew() {
    assertSameCount(3, filled -> filled.admin().get(ROOT + "users/" + filled.clerk().id()));
  }

  @Test
  void manyPracticesAreGivenAsOneIs() {
    assertSameCount(
        8 + AUDIT,
        filled ->
            filled
                .admin()
                .send(
                    "PUT",
                    ROOT + "users/" + filled.clerk().id() + "/practices",
                    Map.of("allPractices", false, "practiceIds", List.of(filled.practices())),
                    "If-Match",
                    "\"0\""));
  }

  @Test
  void contractWithManyTermsIsReadAsOneWithFew() {
    assertSameCount(2, filled -> filled.manager().get(ROOT + "contracts/" + filled.contract()));
  }

  @Test
  void manyLinesArePricedAsOneIs() {
    assertSameCount(
        3,
        filled ->
            filled
                .manager()
                .send(
                    "POST",
                    ROOT + "pricing/quote",
                    Map.of(
                        "practiceId",
                        filled.practice(),
                        "payerId",
                        filled.payer(),
                        "serviceDate",
                        "2026-07-01",
                        "lines",
                        IntStream.rangeClosed(1, filled.practices().length)
                            .mapToObj(
                                number ->
                                    Map.of("code", "ZZ" + number, "units", 1, "chargeCents", 20000))
                            .toList())));
  }

  @Test
  void manyPatientsAreFoundAsOneIs() {
    Office office = new Office(database, transactions);
    UUID practice = office.practice("QFP");
    UUID payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
    Api desk = new Api(port, office.with("FRONT_DESK").token());
    Map<String, String> question = Map.of("memberId", "ZZM0000001");

    register(desk, practice, payer, 1);
    int first = registering(desk, practice, payer, 1);
    int one = trips.during(() -> desk.send("POST", ROOT + "patients/lookup", question));
    int second = registering(desk, practice, payer, 3);
    IntStream.range(0, 47).forEach(number -> register(desk, practice, payer, 1));
    int many = trips.during(() -> desk.send("POST", ROOT + "patients/lookup", question));

    assertThat(second).as("%s", String.join("\n", trips.seen())).isEqualTo(first);
    assertThat(many)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(one)
        .isLessThanOrEqualTo(3 + AUDIT);
  }

  private int registering(Api desk, UUID practice, UUID payer, int coverages) {
    return trips.during(() -> register(desk, practice, payer, coverages));
  }

  private static void register(Api desk, UUID practice, UUID payer, int coverages) {
    Answer added =
        desk.post(
            ROOT + "patients",
            Map.of(
                "practiceId",
                practice,
                "details",
                PatientIT.details("Wobble", "Testerson", "1980-02-29"),
                "anywayBecause",
                "a test",
                "coverages",
                IntStream.rangeClosed(1, coverages)
                    .mapToObj(
                        order ->
                            CoverageIT.coverage(payer, order, "ZZM0000001", "2026-01-01", null))
                    .toList()));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
  }

  @Test
  void manyTenantsAreReadAsOneIs() {
    Api platform = new Api(port, SignedTokens.LOCAL.platformAdmin());
    IntStream.range(0, 50).forEach(number -> new Office(database, transactions));

    int one = trips.during(() -> platform.get(ROOT + "tenants?limit=1"));
    int many = trips.during(() -> platform.get(ROOT + "tenants?limit=50"));

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isLessThanOrEqualTo(2);
  }

  @Test
  void manyAnswersToSystemChecksAreStoredAsOneIs() {
    int one = storing(1);
    int many = storing(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isLessThanOrEqualTo(3);
  }

  private int storing(int rows) {
    Map<UUID, Set<Tier>> answers =
        database
            .sql(
                """
                insert into system_check (status, started_at)
                select 'RUNNING', now() from generate_series(1, ?) returning id
                """)
            .param(rows)
            .query(UUID.class)
            .list()
            .stream()
            .collect(Collectors.toMap(Function.identity(), id -> Set.of(Tier.KAFKA, Tier.RABBIT)));
    return trips.during(() -> checks.answered(answers));
  }

  @Test
  void manyAnswersOfPayersAreStoredAsOneIs() {
    Office office = new Office(database, transactions);
    UUID practice = office.practice("QFP");
    UUID payer =
        new Api(port, office.with("BILLING_MANAGER").token())
            .post(ROOT + "payers", PayerRuleIT.payer("ZZPAY01"))
            .id();
    register(new Api(port, office.with("FRONT_DESK").token()), practice, payer, 1);

    int one = answering(office, 1);
    int many = answering(office, 50);

    assertThat(many)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(one)
        .isLessThanOrEqualTo(3);
  }

  private int answering(Office office, int rows) {
    Map<UUID, Findings> answers =
        office
            .inside(
                () ->
                    database
                        .sql(
                            """
                            insert into eligibility_check
                              (tenant_id, practice_id, coverage_id, coverage_version, service_type,
                               on_date, source, requested_at)
                            select tenant_id, practice_id, id, version, 'ZA', current_date + n,
                                   'PERSON', now()
                              from coverage, generate_series(1, :rows) n
                            returning id
                            """)
                        .param("rows", rows)
                        .query(UUID.class)
                        .list())
            .stream()
            .collect(Collectors.toMap(Function.identity(), id -> Findings.only(State.ACTIVE)));
    assertThat(answers).hasSize(rows);
    return trips.during(
        () ->
            office.inside(
                () -> {
                  eligibility.answered(answers);
                  return null;
                }));
  }

  @Test
  void manyAnswersAboutAuthorizationsAreStoredAsOneIs() {
    AuthOffice clinic = new AuthOffice(database, transactions, port, "X12_278");
    UUID known = clinic.sent(1);

    int one = deciding(clinic, known, 1);
    int read = reading(clinic);
    int many = deciding(clinic, known, 50);
    int readAll = reading(clinic);

    assertThat(many)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(one)
        .isLessThanOrEqualTo(3);
    assertThat(readAll)
        .as("%s", String.join("\n", trips.seen()))
        .isEqualTo(read)
        .isLessThanOrEqualTo(3 + AUDIT);
  }

  private int reading(AuthOffice clinic) {
    return trips.during(() -> clinic.shown("&limit=100"));
  }

  private int deciding(AuthOffice clinic, UUID known, int rows) {
    Map<UUID, PriorAuth.Answer> answers =
        clinic
            .office
            .inside(
                () ->
                    database
                        .sql(
                            """
                            with more as (
                              insert into prior_auth
                                (tenant_id, practice_id, patient_id, coverage_id, provider_id,
                                 urgency, route, state, asked_at, sent_at)
                              select tenant_id, practice_id, patient_id, coverage_id, provider_id,
                                     urgency, route, 'SENT', now(), now()
                                from prior_auth, generate_series(1, :rows) where id = :known
                              returning id, tenant_id, practice_id),
                            lines as (
                              insert into prior_auth_line
                                (prior_auth_id, tenant_id, practice_id, code, requested_units,
                                 wanted)
                              select id, tenant_id, practice_id, 'ZZ301', 1,
                                     '[2026-01-01,2026-02-01)' from more)
                            select id from more
                            """)
                        .param("rows", rows)
                        .param("known", known)
                        .query(UUID.class)
                        .list())
            .stream()
            .collect(
                Collectors.toMap(
                    Function.identity(),
                    id ->
                        new PriorAuth.Answer(
                            PriorAuth.State.DENIED,
                            null,
                            null,
                            null,
                            false,
                            List.of(new PriorAuth.Granted("ZZ301", 0, null)),
                            null)));
    assertThat(answers).hasSize(rows);
    return trips.during(
        () ->
            clinic.office.inside(
                () -> {
                  authorizations.answered(answers);
                  return null;
                }));
  }

  private void assertSameCount(int most, Function<Filled, Answer> call) {
    int one = count(1, call);
    int many = count(50, call);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one).isBetween(1, most);
  }

  private int count(int rows, Function<Filled, Answer> call) {
    Office office = new Office(database, transactions);
    UUID[] practices =
        IntStream.range(0, rows)
            .mapToObj(number -> office.practice("P" + (100 + number)))
            .toArray(UUID[]::new);
    office.inside(
        () ->
            database
                .sql(
                    """
                    with number as (select generate_series(1, :rows) as n),
                    one as (
                      insert into provider (tenant_id, practice_id, npi, first_name, last_name)
                      select tenant_id, id, npi, 'Ada', 'Demo' from practice),
                    two as (
                      insert into payer
                        (tenant_id, electronic_id, name, kind, claim_filing_indicator)
                      select :tenant, 'ZZPAY' || n, 'Demo', 'COMMERCIAL', 'ZZ' from number
                      returning id),
                    contracts as (
                      insert into contract
                        (tenant_id, practice_id, payer_id, name, version, effective, mpr_percents,
                         status)
                      select :tenant, (select min(id::text)::uuid from practice), id, 'Demo', 1,
                             '[2026-01-01,)', '{100,50}', 'ACTIVE' from two
                      returning id, practice_id, payer_id),
                    schedules as (
                      insert into fee_schedule (tenant_id, payer_id, name, version, effective)
                      select :tenant, id, 'Demo', 'v1', '[2026-01-01,)' from two
                      returning id, payer_id),
                    fees as (
                      insert into fee_schedule_line (tenant_id, fee_schedule_id, code, amount_cents)
                      select :tenant, id, 'ZZ' || n, 10000 from schedules, number),
                    terms as (
                      insert into contract_term
                        (tenant_id, practice_id, contract_id, priority, code_match, method,
                         fee_schedule_id, percent, lesser_of_charge)
                      select :tenant, practice_id, contracts.id, n, jsonb_build_array('ZZ' || n),
                             'FEE_SCHEDULE', schedules.id, 110, true
                        from contracts join schedules using (payer_id), number),
                    three as (
                      insert into code_set
                        (tenant_id, kind, name, version, effective, source, licence_attested_by,
                         licence_attested_at)
                      select :tenant, 'PROCEDURE', 'Demo', 'v' || n, '[2026-01-01,)', 'Invented',
                             'Test Person', now() from number)
                    insert into adjustment_role_map (tenant_id, group_code, reason_code, role)
                    select :tenant, 'PROVIDER', 'ZZ' || n, 'CONTRACTUAL' from number
                    """)
                .param("rows", rows)
                .param("tenant", office.tenant)
                .update());
    Worker clerk = null;
    for (int number = 0; number < rows; number++) {
      clerk = office.worker(List.of("BILLER", "CODER"), false, practices);
    }
    Filled filled =
        new Filled(
            office,
            clerk,
            practices,
            new Api(port, office.with("TENANT_ADMIN").token()),
            new Api(port, office.with("BILLING_MANAGER").token()),
            first(office, "contract"),
            first(office, "practice"),
            first(office, "payer"));
    filled.admin().get(ROOT + "me");
    filled.manager().get(ROOT + "me");
    return trips.during(() -> assertThat(call.apply(filled).status()).isEqualTo(200));
  }

  private UUID first(Office office, String table) {
    return office.inside(
        () -> database.sql("select min(id::text)::uuid from " + table).query(UUID.class).single());
  }
}
