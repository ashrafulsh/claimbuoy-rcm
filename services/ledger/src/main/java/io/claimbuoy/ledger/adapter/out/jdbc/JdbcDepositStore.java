package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.DepositStore;
import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.domain.posting.BusinessDays;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcDepositStore implements DepositStore {

  private static final Integer[] DAYS_BEFORE =
      BusinessDays.matchingDaysBefore().toArray(Integer[]::new);
  private static final Integer[] DAYS_AFTER =
      BusinessDays.matchingDaysAfter().toArray(Integer[]::new);
  private static final String KEPT =
      """
      select deposit.*, payment.remittance_id, payment.payer_id, payment.trace_no,
             payment.payment_date, payer.name as payer_name,
             case when deposit.state = 'MATCHED' then null
                  when deposit.attempt > 1 then 'TAKEN_BACK'
                  when same.numbers = 0 then 'NO_PAYMENT'
                  when same.amounts = 0 then 'OTHER_AMOUNT'
                  when same.free = 0 then 'HAS_DEPOSIT'
                  when same.booked = 0 then 'NOT_POSTED'
                  else 'CHOICE' end as problem
        from deposit
        left join remit_posting payment on payment.deposit_id = deposit.id
        left join payer_ref payer on payer.payer_id = payment.payer_id
        left join lateral (
          select count(*) as numbers,
                 count(*) filter (where total_cents = deposit.amount_cents) as amounts,
                 count(*) filter (
                   where total_cents = deposit.amount_cents and deposit_id is null) as free,
                 count(*) filter (
                   where total_cents = deposit.amount_cents and deposit_id is null
                     and state in %s) as booked
            from remit_posting
           where practice_id = deposit.practice_id and trace_no = deposit.reference
             and deposit.state = 'OPEN') same on true
      """
          .formatted(JdbcPostingReads.BOOKED);

  private final JdbcClient database;

  JdbcDepositStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public void hold() {
    database
        .sql(
            """
            select count(*)
              from (select pg_advisory_xact_lock(hashtextextended('deposits ' || :tenant, 0)))
                   as held
            """)
        .param("tenant", TenantContext.require().tenant().toString())
        .query(Long.class)
        .single();
  }

  @Override
  public List<UUID> add(UUID practice, List<Fresh> deposits) {
    return database
        .sql(
            """
            insert into deposit
              (tenant_id, practice_id, deposit_date, amount_cents, reference, created_by)
            select :tenant, :practice, day, cents, reference, :actor
              from unnest(:days::date[], :cents::bigint[], :references::text[]) with ordinality
                   as told (day, cents, reference, place)
             order by place
            on conflict (practice_id, reference, amount_cents, deposit_date) do nothing
            returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", practice)
        .param("actor", TenantContext.require().actor())
        .param("days", deposits.stream().map(one -> one.day().toString()).toArray(String[]::new))
        .param("cents", deposits.stream().map(Fresh::cents).toArray(Long[]::new))
        .param("references", deposits.stream().map(Fresh::reference).toArray(String[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Pair> pairs(int most) {
    return database
        .sql(
            """
            select id, attempt, practice_id, deposit_date, amount_cents, remittance_id, payer_id
              from (
                select deposit.id, deposit.attempt, deposit.practice_id, deposit.deposit_date,
                       deposit.amount_cents, payment.remittance_id, payment.payer_id,
                       count(*) over (partition by deposit.id) as payments,
                       count(*) over (partition by payment.remittance_id) as deposits
                  from deposit
                  join remit_posting payment
                    on payment.practice_id = deposit.practice_id
                   and payment.trace_no = deposit.reference
                   and payment.total_cents = deposit.amount_cents
                   and payment.deposit_id is null
                   and payment.state in %s
                   and payment.payment_date
                         between deposit.deposit_date
                                   - (:before::integer[])[extract(isodow from deposit_date)::int]
                             and deposit.deposit_date
                                   + (:after::integer[])[extract(isodow from deposit_date)::int]
                 where deposit.state = 'OPEN' and deposit.attempt = 1) fitting
             where payments = 1 and deposits = 1
             order by id
             limit :most
            """
                .formatted(JdbcPostingReads.BOOKED))
        .param("before", DAYS_BEFORE)
        .param("after", DAYS_AFTER)
        .param("most", most)
        .query(
            (row, number) ->
                new Pair(
                    row.getObject("id", UUID.class),
                    row.getInt("attempt"),
                    row.getObject("practice_id", UUID.class),
                    row.getObject("deposit_date", LocalDate.class),
                    row.getLong("amount_cents"),
                    row.getObject("remittance_id", UUID.class),
                    row.getObject("payer_id", UUID.class)))
        .list();
  }

  @Override
  public void match(Map<Pair, UUID> entries) {
    int changed =
        database
            .sql(
                """
                with told as (
                  select * from unnest(:deposits::uuid[], :remittances::uuid[], :entries::uuid[])
                                as told (deposit, remittance, entry)),
                booked as (
                  update deposit set state = 'MATCHED', entry_id = told.entry
                    from told where deposit.id = told.deposit and deposit.state = 'OPEN'
                  returning deposit.id)
                update remit_posting set deposit_id = told.deposit
                  from told join booked on booked.id = told.deposit
                 where remit_posting.remittance_id = told.remittance
                   and remit_posting.deposit_id is null
                   and remit_posting.state in %s
                """
                    .formatted(JdbcPostingReads.BOOKED))
            .param("deposits", column(entries.keySet(), Pair::deposit))
            .param("remittances", column(entries.keySet(), Pair::remittance))
            .param("entries", entries.values().toArray(UUID[]::new))
            .update();
    if (changed != entries.size()) {
      throw new IllegalStateException("a deposit or its payment changed while it was matched");
    }
  }

  private static UUID[] column(Collection<Pair> pairs, Function<Pair, UUID> column) {
    return pairs.stream().map(column).toArray(UUID[]::new);
  }

  @Override
  public void open(UUID id) {
    database
        .sql("update remit_posting set deposit_id = null where deposit_id = :id")
        .param("id", id)
        .update();
    database
        .sql(
            """
            update deposit set state = 'OPEN', entry_id = null, attempt = attempt + 1
             where id = :id and state = 'MATCHED'
            """)
        .param("id", id)
        .update();
  }

  @Override
  public Optional<Kept> find(UUID id) {
    return database
        .sql(KEPT + " where deposit.id = :id")
        .param("id", id)
        .query((row, number) -> kept(row))
        .optional();
  }

  @Override
  public List<Kept> page(UUID practice, State state, Place after, int most) {
    return database
        .sql(
            KEPT
                + """
                 where deposit.practice_id = :practice
                   and (cast(:state as text) is null or deposit.state = :state)
                   and (cast(:day as date) is null
                        or (deposit.deposit_date, deposit.id)
                             < (cast(:day as date), cast(:id as uuid)))
                 order by deposit.deposit_date desc, deposit.id desc
                 limit :most
                """)
        .param("practice", practice)
        .param("state", state == null ? null : state.name())
        .param("day", after == null ? null : after.day())
        .param("id", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> kept(row))
        .list();
  }

  private static Kept kept(ResultSet row) throws SQLException {
    String problem = row.getString("problem");
    UUID remittance = row.getObject("remittance_id", UUID.class);
    return new Kept(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("deposit_date", LocalDate.class),
        row.getLong("amount_cents"),
        row.getString("reference"),
        State.valueOf(row.getString("state")),
        row.getInt("attempt"),
        row.getObject("entry_id", UUID.class),
        problem == null ? null : Problem.valueOf(problem),
        remittance == null
            ? null
            : new Paid(
                remittance,
                row.getObject("payer_id", UUID.class),
                row.getString("payer_name"),
                row.getString("trace_no"),
                row.getObject("payment_date", LocalDate.class)));
  }
}
