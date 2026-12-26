package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.adapter.in.schedule.LedgerWatch;
import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.LedgerChecks;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
class LedgerCheckIT {

  private static final String RESULT =
      "select difference_cents || ' ' || ok from ledger_check order by checked_at";

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;
  @Autowired private LedgerChecks checks;

  @Test
  void walksEveryTenant() {
    Books right = new Books(database, transaction, journal);
    Books wrong = new Books(database, transaction, journal);
    right.postOne(right.charge(15_000));
    wrong.postOne(wrong.charge(15_000));
    wrong.change("update account_balance set balance_cents = 14999 where account_code = 1100");
    wrong.change(
        "insert into ledger_check (tenant_id, checked_at, difference_cents)"
            + " select tenant_id, now() - interval '91 days', 0 from practice_ref");
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    new LedgerWatch(
            new TenantWalk(() -> List.of(right.tenant, wrong.tenant), metrics), checks, metrics)
        .look();

    assertThat(right.rows(RESULT)).containsExactly("0 true");
    assertThat(wrong.rows(RESULT)).containsExactly("1 false");
    assertThat(metrics.get("cb.ledger.difference.cents").gauge().value()).isEqualTo(1);
  }

  @Test
  void aBalanceWithoutAnEntryIsFound() {
    Books books = new Books(database, transaction, journal);
    books.postOne(books.charge(700));
    books.change(
        "insert into account_balance"
            + " (tenant_id, practice_id, account_code, dim_key, balance_cents)"
            + " select tenant_id, practice_id, 1010, 'x', -5 from practice_ref");

    assertThat(books.inside(checks::check)).isEqualByComparingTo("5");
  }

  @Test
  void anEmptyListOfTenantsFails() {
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    LedgerWatch watch = new LedgerWatch(new TenantWalk(List::of, metrics), checks, metrics);

    assertThatThrownBy(watch::look).hasMessageContaining("found no tenant");
  }
}
