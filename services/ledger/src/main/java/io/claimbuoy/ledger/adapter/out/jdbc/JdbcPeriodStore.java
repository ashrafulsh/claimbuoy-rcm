package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.PeriodStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPeriodStore implements PeriodStore {

  private final JdbcClient database;

  JdbcPeriodStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<Kept> page(UUID practice, LocalDate before, int most) {
    return database
        .sql(
            """
            select * from fiscal_period
             where practice_id = :practice
               and (cast(:before as date) is null or month < cast(:before as date))
             order by month desc limit :most
            """)
        .param("practice", practice)
        .param("before", before)
        .param("most", most)
        .query((row, number) -> kept(row))
        .list();
  }

  @Override
  public Optional<Kept> find(UUID id) {
    return database
        .sql("select * from fiscal_period where id = :id")
        .param("id", id)
        .query((row, number) -> kept(row))
        .optional();
  }

  @Override
  public boolean close(UUID id, int version, UUID actor) {
    return database
            .sql(
                """
                update fiscal_period
                   set state = 'CLOSED', closed_by = :actor, closed_at = now(),
                       version = version + 1
                 where id = :id and version = :version and state = 'OPEN'
                """)
            .param("actor", actor)
            .param("id", id)
            .param("version", version)
            .update()
        == 1;
  }

  @Override
  public boolean hasOpenExceptions(UUID practice, LocalDate month) {
    return database
        .sql(
            """
            select exists (
              select from posting_exception problem
                join remit_posting payment on payment.remittance_id = problem.remittance_id
                left join remit_claim_posting claim on claim.id = problem.remit_claim_posting_id
                left join provider_adjustment provider
                  on provider.id = problem.provider_adjustment_id
                left join journal_entry entry
                  on entry.id = coalesce(claim.entry_id, provider.entry_id)
               where problem.practice_id = :practice and problem.state = 'OPEN'
                 and date_trunc('month', coalesce(entry.effective_on, payment.payment_date))::date
                       = :month)
            """)
        .param("practice", practice)
        .param("month", month)
        .query(Boolean.class)
        .single();
  }

  @Override
  public boolean reopen(UUID id, int version, String reason, UUID actor) {
    return database
            .sql(
                """
                with opened as (
                  update fiscal_period
                     set state = 'OPEN', closed_by = null, closed_at = null,
                         reopen_reason = :reason, version = version + 1
                   where id = :id and version = :version and state = 'CLOSED'
                  returning id, tenant_id, practice_id)
                insert into period_reopening (tenant_id, practice_id, period_id, reason, actor_id)
                select tenant_id, practice_id, id, :reason, :actor from opened
                """)
            .param("reason", reason)
            .param("actor", actor)
            .param("id", id)
            .param("version", version)
            .update()
        == 1;
  }

  private static Kept kept(ResultSet row) throws SQLException {
    Timestamp closed = row.getTimestamp("closed_at");
    return new Kept(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("month", LocalDate.class),
        closed != null,
        closed == null ? null : closed.toInstant(),
        row.getString("reopen_reason"),
        row.getInt("version"));
  }
}
