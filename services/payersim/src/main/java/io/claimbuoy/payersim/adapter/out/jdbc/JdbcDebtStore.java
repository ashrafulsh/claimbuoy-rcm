package io.claimbuoy.payersim.adapter.out.jdbc;

import io.claimbuoy.payersim.application.DebtStore;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcDebtStore implements DebtStore {

  private final JdbcClient database;

  JdbcDebtStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public void announce(String partner, UUID answer, List<Debt> debts) {
    database
        .sql(
            """
            insert into sim_debt (partner, event_id, payer, npi, reason, reference, cents)
            select ?, ?, one.* from unnest(?::text[], ?::text[], ?::text[], ?::text[], ?::bigint[]) one
            """)
        .params(
            partner,
            answer,
            debts.stream().map(Debt::payer).toArray(String[]::new),
            debts.stream().map(Debt::npi).toArray(String[]::new),
            debts.stream().map(Debt::reason).toArray(String[]::new),
            debts.stream().map(Debt::reference).toArray(String[]::new),
            debts.stream().map(Debt::cents).toArray(Long[]::new))
        .update();
  }

  @Override
  public List<Announced> announced(String partner) {
    return database
        .sql(
            """
            select debt.id, payer, npi, reason, reference, cents
              from sim_debt debt join sim_event on sim_event.id = debt.event_id
             where debt.partner = ? and collected_at is null and done_at is not null
             order by debt.id limit 100 for update of debt
            """)
        .param(partner)
        .query(
            (row, number) ->
                new Announced(
                    row.getObject("id", UUID.class),
                    new Debt(
                        row.getString("payer"),
                        row.getString("npi"),
                        row.getString("reason"),
                        row.getString("reference"),
                        row.getLong("cents"))))
        .list();
  }

  @Override
  public void collected(Collection<UUID> debts) {
    database
        .sql("update sim_debt set collected_at = now() where id = any(?)")
        .param(debts.toArray(UUID[]::new))
        .update();
  }
}
