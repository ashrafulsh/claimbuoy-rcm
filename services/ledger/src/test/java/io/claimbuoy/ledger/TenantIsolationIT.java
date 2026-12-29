package io.claimbuoy.ledger;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.LedgerChecks;
import io.claimbuoy.ledger.domain.ChargedVisit;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.TenantIsolation;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;

@ContextConfiguration(initializers = LedgerServices.class)
class TenantIsolationIT extends TenantIsolation {

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;
  @Autowired private LedgerChecks checks;

  @Override
  protected UUID tenantWithARowInEveryTable() {
    UUID tenant = super.tenantWithARowInEveryTable();
    ChargedVisit visit =
        new ChargedVisit(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            Books.DAY,
            Books.lines(100));
    TenantContext.run(
        TenantScope.wholeTenant(tenant),
        () ->
            transaction.executeWithoutResult(
                status -> {
                  journal.post(List.of(visit.entry(Books.DAY)));
                  checks.check();
                  database
                      .sql(
                          """
                          insert into period_reopening
                            (tenant_id, practice_id, period_id, reason, actor_id)
                          select tenant_id, practice_id, id, 'One file came late', uuidv7()
                            from fiscal_period
                          """)
                      .update();
                  database
                      .sql(
                          """
                          with claim as (
                            insert into claim_ref
                              (claim_id, tenant_id, practice_id, payer_id, encounter_id,
                               patient_id, order_no)
                            select uuidv7(), tenant_id, practice_id, id, id, id, 1
                              from fiscal_period
                            returning claim_id, tenant_id, practice_id),
                          line as (
                            insert into claim_line_ref
                              (claim_line_id, tenant_id, practice_id, claim_id, charge_line_id,
                               line_no, code, charge_cents)
                            select claim_id, tenant_id, practice_id, claim_id, claim_id, 1, 'ZZ101',
                                   100 from claim)
                          insert into claim_pcn_ref
                            (tenant_id, pcn, practice_id, claim_id, seq, frequency)
                          select tenant_id, 'ZZ1', practice_id, claim_id, 1, '1' from claim
                          """)
                      .update();
                  database
                      .sql(
                          """
                          with payment as (
                            insert into remit_posting
                              (remittance_id, tenant_id, practice_id, payer_id, trace_no,
                               payment_date, total_cents, claim_count)
                            select uuidv7(), tenant_id, practice_id, id, 'ZZ1', current_date, 0, 1
                              from fiscal_period
                            returning remittance_id, tenant_id, practice_id),
                          claim as (
                            insert into remit_claim_posting
                              (id, tenant_id, practice_id, remittance_id, position, payload)
                            select remittance_id, tenant_id, practice_id, remittance_id, 1, '{}'
                              from payment),
                          entry as (
                            insert into provider_adjustment
                              (id, tenant_id, practice_id, remittance_id, payer_id, reason,
                               amount_cents)
                            select remittance_id, tenant_id, practice_id, remittance_id,
                                   remittance_id, 'WO', 1 from payment)
                          insert into posting_exception
                            (tenant_id, practice_id, remittance_id, remit_claim_posting_id, reason,
                             amount_cents)
                          select tenant_id, practice_id, remittance_id, remittance_id,
                                 'CLAIM_NOT_FOUND', 0 from payment
                          """)
                      .update();
                  database
                      .sql(
                          """
                          insert into deposit
                            (tenant_id, practice_id, deposit_date, amount_cents, reference)
                          select tenant_id, practice_id, current_date, 1, 'ZZ1' from fiscal_period
                          """)
                      .update();
                  database
                      .sql(
                          """
                          with entry as (
                            select entry_id, tenant_id, practice_id, charge_line_id, account_code
                              from journal_line where amount_cents > 0 limit 1),
                          moved as (
                            insert into transfer
                              (tenant_id, practice_id, charge_line_id, from_account, to_account,
                               amount_cents, reason, entry_id)
                            select tenant_id, practice_id, charge_line_id, account_code,
                                   account_code, 1, 'TEST', entry_id from entry),
                          undone as (
                            insert into line_undo
                              (tenant_id, practice_id, charge_line_id, undoes_entry_id,
                               amount_cents, cause_type, cause_id, entry_id)
                            select tenant_id, practice_id, charge_line_id, entry_id, 1, 'TEST',
                                   entry_id, entry_id from entry),
                          carried as (
                            insert into payer_carry_forward
                              (id, tenant_id, practice_id, payer_id, opened_by_remittance,
                               amount_cents)
                            select remittance_id, tenant_id, practice_id, payer_id, remittance_id,
                                   1 from remit_posting),
                          asked as (
                            insert into approval_request
                              (tenant_id, practice_id, kind, subject_type, subject_id,
                               amount_cents, reason, requested_by)
                            select tenant_id, practice_id, 'UNPOST_FILE', 'REMITTANCE',
                                   entry_id, 1, 'TEST', entry_id from entry)
                          insert into ledger_task
                            (tenant_id, practice_id, kind, subject_type, subject_id)
                          select tenant_id, practice_id, 'WAIT_CORRECTION', 'CLAIM', entry_id
                            from entry
                          """)
                      .update();
                }));
    return tenant;
  }
}
