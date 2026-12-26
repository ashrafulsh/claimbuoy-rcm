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
                }));
    return tenant;
  }
}
