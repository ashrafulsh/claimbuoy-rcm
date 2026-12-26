package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.LedgerCheckStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcLedgerCheckStore implements LedgerCheckStore {

  private final JdbcClient database;

  JdbcLedgerCheckStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public BigDecimal compare() {
    return database
        .sql(
            """
            with journal as (
              select account_code, key.dim_key, sum(amount_cents) as cents
                from journal_line
               cross join lateral balance_key(
                       account_code, practice_id, charge_line_id, payer_id, patient_account_id)
                     as key (dim_key)
               group by account_code, key.dim_key)
            select abs(coalesce(sum(journal.cents), 0))
                   + coalesce(sum(abs(coalesce(journal.cents, 0)
                                      - coalesce(balance.balance_cents, 0))), 0)
              from journal full join account_balance balance using (account_code, dim_key)
            """)
        .query(BigDecimal.class)
        .single();
  }

  @Override
  public void keep(BigDecimal difference, Duration kept) {
    database
        .sql(
            """
            with old as (
              delete from ledger_check
               where checked_at < now() - make_interval(secs => :kept))
            insert into ledger_check (tenant_id, checked_at, difference_cents)
            values (:tenant, now(), :difference)
            """)
        .param("kept", kept.toSeconds())
        .param("tenant", TenantContext.require().tenant())
        .param("difference", difference)
        .update();
  }
}
