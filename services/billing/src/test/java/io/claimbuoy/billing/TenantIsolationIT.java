package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.platform.tenancy.TenantTables;
import io.claimbuoy.testkit.TenantIsolation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@ContextConfiguration(initializers = BillingServices.class)
class TenantIsolationIT extends TenantIsolation {

  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private TenantTables tables;

  @Value("${spring.flyway.url}")
  private String address;

  @Value("${postgres_billing_owner}")
  private String ownerPassword;

  private Office owner;
  private Office stranger;

  @BeforeEach
  void openTwoOffices() {
    owner = new Office(database, transactions);
    stranger = new Office(database, transactions);
    owner.worker(List.of("BILLER"), false, owner.practice("QFP"));
    owner.inside(
        () ->
            database
                .sql(
                    """
                    with one as (
                      insert into provider (tenant_id, practice_id, npi, first_name, last_name)
                      select tenant_id, id, npi, 'Ada', 'Demo' from practice returning id),
                    two as (
                      insert into payer
                        (tenant_id, electronic_id, name, kind, claim_filing_indicator)
                      values (:tenant, 'ZZPAY01', 'Demo Health', 'COMMERCIAL', 'ZZ') returning id),
                    three as (
                      insert into payer_rule
                        (tenant_id, payer_id, effective, filing_unit, filing_value,
                         secondary_filing_basis, corrected_claim_policy, corrected_filing_days,
                         prior_auth_route, appeal_levels, notice_presumed_days)
                      select :tenant, id, '[2026-01-01,)', 'DAY', 90, 'SERVICE_DATE', 'FREQ_7_8',
                             180, 'NONE', '[]', 0 from two),
                    four as (
                      insert into code_set
                        (tenant_id, kind, name, version, effective, source, licence_attested_by,
                         licence_attested_at)
                      values (:tenant, 'PROCEDURE', 'Demo', 'v1', '[2026-01-01,)', 'Invented',
                              'Test Person', now()) returning id),
                    five as (
                      insert into code_entry (tenant_id, code_set_id, code, description, effective)
                      select :tenant, id, 'ZZ101', 'Demo', '[2026-01-01,)' from four),
                    six as (
                      insert into code_pair_edit
                        (tenant_id, code_set_id, column_one, column_two, modifier_allowed, effective)
                      select :tenant, id, 'ZZ101', 'ZZ201', true, '[2026-01-01,)' from four),
                    seven as (
                      insert into code_unit_edit (tenant_id, code_set_id, code, max_units, basis)
                      select :tenant, id, 'ZZ101', 2, 'DAY' from four),
                    eight as (
                      insert into fee_schedule (tenant_id, payer_id, name, version, effective)
                      select :tenant, id, 'Demo', 'v1', '[2026-01-01,)' from two returning id),
                    nine as (
                      insert into fee_schedule_line (tenant_id, fee_schedule_id, code, amount_cents)
                      select :tenant, id, 'ZZ101', 10000 from eight),
                    ten as (
                      insert into contract
                        (tenant_id, practice_id, payer_id, name, version, effective, mpr_percents)
                      select :tenant, practice.id, two.id, 'Demo', 1, '[2026-01-01,)', '{100}'
                        from practice, two returning id, practice_id),
                    eleven as (
                      insert into contract_term
                        (tenant_id, practice_id, contract_id, priority, code_match, method,
                         flat_cents, lesser_of_charge)
                      select :tenant, practice_id, id, 10, '["*"]', 'FLAT', 100, false from ten),
                    twelve as (
                      insert into patient_counter (practice_id, tenant_id, last)
                      select id, tenant_id, 1 from practice),
                    thirteen as (
                      insert into patient
                        (id, tenant_id, practice_id, number, first_name_enc, last_name_enc,
                         birth_date_enc, birth_year, sex_code, name_dob_bidx)
                      select gen_random_uuid(), tenant_id, id, 'P00000001', '', '', '', 1980, 'U',
                             sha256('') from practice returning id, practice_id),
                    fourteen as (
                      insert into coverage
                        (id, tenant_id, practice_id, patient_id, payer_id, order_no, relationship,
                         member_id_enc, member_id_bidx, effective)
                      select gen_random_uuid(), :tenant, practice_id, thirteen.id, two.id, 1, 'SELF',
                             '', sha256(''), '[2026-01-01,)' from thirteen, two
                      returning id, practice_id, patient_id),
                    fifteen as (
                      insert into eligibility_check
                        (tenant_id, practice_id, coverage_id, coverage_version, service_type,
                         on_date, source, requested_at)
                      select :tenant, practice_id, id, 0, 'ZA', '2026-07-31', 'PERSON', now()
                        from fourteen),
                    sixteen as (
                      insert into planned_visit
                        (tenant_id, practice_id, patient_id, coverage_id, visit_date, source)
                      select :tenant, practice_id, patient_id, id, '2026-07-31', 'PERSON'
                        from fourteen),
                    seventeen as (
                      insert into prior_auth
                        (tenant_id, practice_id, patient_id, coverage_id, provider_id, urgency,
                         route)
                      select :tenant, practice_id, patient_id, fourteen.id, one.id, 'STANDARD',
                             'MANUAL' from fourteen, one
                      returning id, practice_id),
                    eighteen as (
                      insert into prior_auth_line
                        (prior_auth_id, tenant_id, practice_id, code, requested_units, wanted)
                      select id, :tenant, practice_id, 'ZZ301', 2, '[2026-07-01,2026-08-01)'
                        from seventeen),
                    nineteen as (
                      insert into prior_auth_answer
                        (prior_auth_id, tenant_id, practice_id, at, state, counted)
                      select id, :tenant, practice_id, now(), 'PENDED', true from seventeen)
                    insert into adjustment_role_map (tenant_id, group_code, reason_code, role)
                    values (:tenant, 'PROVIDER', 'ZZ001', 'CONTRACTUAL')
                    """)
                .param("tenant", owner.tenant)
                .update());
    writeAVisit();
  }

  private void writeAVisit() {
    for (String sql :
        List.of(
            """
            insert into encounter
              (tenant_id, practice_id, patient_id, provider_id, service_date, place_of_service)
            select patient.tenant_id, patient.practice_id, patient.id, provider.id, '2026-07-31', '11'
              from patient, provider
            """,
            """
            insert into encounter_diagnosis (encounter_id, tenant_id, practice_id, position, code)
            select id, tenant_id, practice_id, 1, 'ZZD01' from encounter
            """,
            """
            insert into charge_line
              (tenant_id, practice_id, encounter_id, line_no, code, units, charge_cents)
            select tenant_id, practice_id, id, 1, 'ZZ101', 1, 10000 from encounter
            """,
            "insert into scrub_rule_set (tenant_id, number) select tenant_id, 1 from encounter",
            """
            insert into scrub_rule
              (tenant_id, rule_set_id, code, name, severity, scope, condition, message, fix_text,
               target)
            select tenant_id, id, 'TRY-001', 'Try', 'ERROR', '{}', '{}', 'Seen', 'Do it', 'LINE'
              from scrub_rule_set
            """,
            """
            insert into scrub_test_run (tenant_id, rule_set_id, set_version)
            select tenant_id, id, 0 from scrub_rule_set
            """,
            """
            insert into scrub_run
              (tenant_id, practice_id, encounter_id, service_date, rule_set_id, set_number,
               subject_hash, content_hash, errors, warnings, micros)
            select known.tenant_id, practice_id, known.id, service_date, sets.id, 1, repeat('a', 64),
                   repeat('b', 64), 1, 0, 0
              from encounter known, scrub_rule_set sets
            """,
            """
            insert into scrub_finding
              (tenant_id, practice_id, scrub_run_id, rule_id, code, severity, inputs, message,
               content_hash)
            select run.tenant_id, practice_id, run.id, rule.id, rule.code, 'ERROR', '{}', 'Seen',
                   content_hash
              from scrub_run run, scrub_rule rule
            """,
            """
            insert into claim
              (tenant_id, practice_id, encounter_id, coverage_id, payer_id, order_no, service_date,
               charge_cents)
            select visit.tenant_id, visit.practice_id, visit.id, cover.id, cover.payer_id, 1,
                   visit.service_date, 10000
              from encounter visit, coverage cover
            """,
            """
            insert into claim_line
              (tenant_id, practice_id, claim_id, charge_line_id, line_no, charge_cents, no_price,
               price_steps)
            select claim.tenant_id, claim.practice_id, claim.id, line.id, 1, 10000, 'NO_FEE', '[]'
              from claim, charge_line line
            """,
            """
            insert into claim_batch (tenant_id, practice_id, payer_id, claims)
            select tenant_id, practice_id, payer_id, 1 from claim
            """,
            """
            insert into claim_submission
              (id, tenant_id, practice_id, claim_id, seq, pcn, frequency, coverage_id, content_enc,
               content_hash, batch_id, from_state)
            select gen_random_uuid(), claim.tenant_id, claim.practice_id, claim.id, 1,
                   repeat('A', 17), '1', coverage_id, '', sha256(''), batch.id, 'READY'
              from claim, claim_batch batch
            """,
            """
            insert into claim_event (tenant_id, practice_id, claim_id, kind, at)
            select tenant_id, practice_id, id, 'BUILT', now() from claim
            """,
            """
            insert into deadline (tenant_id, practice_id, kind, claim_id, due_on, basis)
            select tenant_id, practice_id, 'FILING_ORIGINAL', id, '2026-10-29', '{}' from claim
            """,
            """
            insert into status_inquiry
              (tenant_id, practice_id, claim_id, submission_id, source, requested_at)
            select tenant_id, practice_id, claim_id, id, 'PERSON', now() from claim_submission
            """)) {
      owner.inside(() -> database.sql(sql).update());
    }
  }

  @Override
  protected UUID tenantWithARowInEveryTable() {
    return withMessages(owner.tenant);
  }

  @Override
  protected UUID anotherTenant() {
    return stranger.tenant;
  }

  @Test
  void tableWithoutAPolicyIsNamed() {
    JdbcClient builder =
        JdbcClient.create(new DriverManagerDataSource(address, "billing_owner", ownerPassword));
    try {
      builder.sql("create table left_open (id int, tenant_id uuid not null)").update();
      builder
          .sql(
              """
              create table half_open (id int, tenant_id uuid not null, practice_id uuid not null)
              """)
          .update();
      builder.sql("select platform.enable_tenant_rls('half_open', false)").query().singleValue();

      builder.sql("create table open_to_us (id int, tenant_id uuid not null)").update();
      builder.sql("select platform.enable_tenant_rls('open_to_us', false)").query().singleValue();
      builder.sql("create policy wide on open_to_us to billing_app using (true)").update();

      assertThat(tables.unprotected()).containsExactly("half_open", "left_open", "open_to_us");
    } finally {
      builder.sql("drop table if exists left_open, half_open, open_to_us").update();
    }
  }
}
