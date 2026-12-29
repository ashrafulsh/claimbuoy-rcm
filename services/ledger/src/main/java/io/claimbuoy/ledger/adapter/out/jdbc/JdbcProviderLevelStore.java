package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.ProviderEntry;
import io.claimbuoy.ledger.application.ProviderLevelStore;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcProviderLevelStore implements ProviderLevelStore {

  private final JdbcClient database;
  private final JdbcTemplate batches;

  JdbcProviderLevelStore(JdbcClient database, JdbcTemplate batches) {
    this.database = database;
    this.batches = batches;
  }

  @Override
  public void sort(Payment payment, List<Sorted> entries) {
    database
        .sql(
            """
            with sorted as (
              update provider_adjustment entry
                 set entry_id = coalesce(entry.entry_id, found.entry),
                     linked_posting_id = found.posting,
                     state = case when found.posting is null then found.state else 'LINKED' end
                from (
                  select wanted.id, wanted.entry, wanted.state, back.id as posting
                    from unnest(:ids::uuid[], :entries::uuid[], :references::text[],
                                :states::text[]) as wanted (id, entry, reference, state)
                    left join lateral (
                      select claim.id
                        from remit_claim_posting claim
                        join remit_posting file on file.remittance_id = claim.remittance_id
                       where claim.practice_id = :practice and claim.pccn = wanted.reference
                         and claim.payload ->> 'status' = '22' and claim.state <> 'UNPOSTED'
                         and file.payer_id = :payer
                       order by file.payment_date, file.created_at, claim.position
                       limit 1) back on true) found
               where entry.id = found.id
              returning entry.id, entry.state)
            insert into ledger_task
              (tenant_id, practice_id, kind, subject_type, subject_id, payer_id)
            select :tenant, :practice, 'PROVIDER_LEVEL_REVIEW', 'PROVIDER_ADJUSTMENT', id, :payer
              from sorted where state = 'REVIEW'
            on conflict (kind, subject_id) where state = 'OPEN' do nothing
            """)
        .param("ids", entries.stream().map(Sorted::id).toArray(UUID[]::new))
        .param("entries", entries.stream().map(Sorted::entry).toArray(UUID[]::new))
        .param("references", entries.stream().map(Sorted::reference).toArray(String[]::new))
        .param("states", entries.stream().map(one -> one.state().name()).toArray(String[]::new))
        .param("tenant", TenantContext.require().tenant())
        .param("practice", payment.practice())
        .param("payer", payment.payer())
        .update();
  }

  @Override
  public void lookAtTakebacks(Payment payment, UUID subject) {
    database
        .sql(
            """
            with owed as (
              select balance_cents > 0 as unexplained from account_balance
               where account_code = 2300
                 and dim_key = balance_key(2300::smallint, :practice, null, :payer, null)),
            closed as (
              update ledger_task set state = 'DONE'
               where practice_id = :practice and state = 'OPEN' and kind = 'TAKEBACK_UNKNOWN'
                 and payer_id = :payer and not (select unexplained from owed))
            insert into ledger_task
              (tenant_id, practice_id, kind, subject_type, subject_id, payer_id)
            select :tenant, :practice, 'TAKEBACK_UNKNOWN', 'PROVIDER_ADJUSTMENT', :subject, :payer
              from owed
             where unexplained
               and not exists (
                 select from ledger_task
                  where practice_id = :practice and state = 'OPEN' and kind = 'TAKEBACK_UNKNOWN'
                    and payer_id = :payer)
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", payment.practice())
        .param("payer", payment.payer())
        .param("subject", subject)
        .update();
  }

  @Override
  public void carry(Payment payment, List<ProviderEntry> entries) {
    UUID tenant = TenantContext.require().tenant();
    batches.batchUpdate(
        """
        insert into payer_carry_forward
          (id, tenant_id, practice_id, payer_id, opened_by_remittance, amount_cents)
        values (?, ?, ?, ?, ?, ?)
        """,
        entries.stream()
            .map(
                one ->
                    new Object[] {
                      one.id(),
                      tenant,
                      payment.practice(),
                      payment.payer(),
                      payment.id(),
                      -one.cents()
                    })
            .toList());
  }

  @Override
  public List<Carried> holdCarried(Payment payment, int most) {
    return database
        .sql(
            """
            select carried.id, opened.trace_no, carried.amount_cents
              from payer_carry_forward carried
              join remit_posting opened on opened.remittance_id = carried.opened_by_remittance
             where carried.practice_id = :practice and carried.payer_id = :payer
               and carried.closed_by_remittance is null
               and carried.opened_by_remittance <> :remittance
               and opened.state <> 'UNPOSTING'
             order by opened.payment_date, opened.created_at, carried.id
             limit :most
               for update of carried
            """)
        .param("practice", payment.practice())
        .param("payer", payment.payer())
        .param("remittance", payment.id())
        .param("most", most)
        .query(
            (row, number) ->
                new Carried(
                    row.getObject("id", UUID.class),
                    row.getString("trace_no"),
                    row.getLong("amount_cents")))
        .list();
  }

  @Override
  public void carriedBack(UUID remittance, Collection<UUID> carried) {
    database
        .sql(
            """
            update payer_carry_forward set closed_by_remittance = :remittance
             where id = any(:carried) and closed_by_remittance is null
            """)
        .param("remittance", remittance)
        .param("carried", carried.toArray(UUID[]::new))
        .update();
  }

  @Override
  public void lookAtCarried(Duration patience) {
    database
        .sql(
            """
            insert into ledger_task
              (tenant_id, practice_id, kind, subject_type, subject_id, payer_id)
            select distinct carried.tenant_id, carried.practice_id, 'CARRY_FORWARD_OPEN',
                   'REMITTANCE', carried.opened_by_remittance, carried.payer_id
              from payer_carry_forward carried
              join remit_posting opened on opened.remittance_id = carried.opened_by_remittance
             where carried.closed_by_remittance is null
               and opened.payment_date < current_date - :days::integer
               and not exists (
                 select from ledger_task task
                  where task.kind = 'CARRY_FORWARD_OPEN'
                    and task.subject_id = carried.opened_by_remittance)
            on conflict (kind, subject_id) where state = 'OPEN' do nothing
            """)
        .param("days", patience.toDays())
        .update();
    database
        .sql(
            """
            update ledger_task task set state = 'DONE'
             where task.state = 'OPEN' and task.kind = 'CARRY_FORWARD_OPEN'
               and not exists (
                 select from payer_carry_forward carried
                  where carried.opened_by_remittance = task.subject_id
                    and carried.closed_by_remittance is null)
            """)
        .update();
  }

  @Override
  public List<UUID> parked(int most) {
    return database
        .sql(
            """
            select distinct remittance_id from posting_exception
             where state = 'OPEN' and reason = 'PROVIDER_LEVEL' limit :most
            """)
        .param("most", most)
        .query(UUID.class)
        .list();
  }

  @Override
  public List<ProviderEntry> holdParked(UUID remittance, int most) {
    return database
        .sql(
            """
            select entry.id, entry.remittance_id, entry.practice_id, entry.payer_id, entry.reason,
                   entry.reference, entry.amount_cents
              from posting_exception problem
              join provider_adjustment entry on entry.id = problem.provider_adjustment_id
             where problem.remittance_id = :remittance and problem.state = 'OPEN'
               and problem.reason = 'PROVIDER_LEVEL'
             order by entry.id
             limit :most
               for update of problem skip locked
            """)
        .param("remittance", remittance)
        .param("most", most)
        .query(JdbcPostingStore::providerEntry)
        .list();
  }

  @Override
  public void moved(UUID remittance, Collection<UUID> entries) {
    database
        .sql(
            """
            update posting_exception
               set state = 'SOLVED', solved_at = now(), solution = 'MOVED'
             where provider_adjustment_id = any(:entries) and state = 'OPEN'
            """)
        .param("entries", entries.toArray(UUID[]::new))
        .update();
    JdbcExceptionStore.close(database, List.of(remittance));
  }

  @Override
  public Map<UUID, List<JournalLine>> standing(UUID remittance, int most) {
    Map<UUID, List<JournalLine>> lines = new LinkedHashMap<>();
    database
        .sql(
            """
            select entry.source_id, line.*
              from journal_entry entry
              join journal_line line on line.entry_id = entry.id
             where entry.source_type = 'PROVIDER_ADJUSTMENT'
               and entry.source_id = any(array(
                     select id from provider_adjustment
                      where remittance_id = :remittance and state <> 'UNPOSTED'
                      order by id limit :most))
             order by entry.source_id, entry.posted_seq, line.no
            """)
        .param("remittance", remittance)
        .param("most", most)
        .query(
            row -> {
              lines
                  .computeIfAbsent(
                      row.getObject("source_id", UUID.class), entry -> new ArrayList<>())
                  .add(JdbcJournalStore.line(row));
            });
    return lines;
  }

  @Override
  public void unposted(Payment payment) {
    database
        .sql(
            """
            with gone as (
              update provider_adjustment set state = 'UNPOSTED', linked_posting_id = null
               where remittance_id = :remittance
              returning id),
            freed as (
              update provider_adjustment set state = 'OPEN', linked_posting_id = null
               where remittance_id <> :remittance
                 and linked_posting_id = any(array(
                       select id from remit_claim_posting where remittance_id = :remittance))),
            solved as (
              update posting_exception
                 set state = 'SOLVED', solved_at = now(), solution = 'FILE_UNPOSTED'
               where remittance_id = :remittance and state = 'OPEN'
                 and provider_adjustment_id is not null),
            carried as (
              update payer_carry_forward
                 set closed_by_remittance =
                       case when closed_by_remittance is null then :remittance::uuid end
               where (opened_by_remittance = :remittance and closed_by_remittance is null)
                  or closed_by_remittance = :remittance)
            update ledger_task set state = 'DONE'
             where kind = 'PROVIDER_LEVEL_REVIEW' and state = 'OPEN'
               and subject_id = any(array(select id from gone))
            """)
        .param("remittance", payment.id())
        .update();
  }

  @Override
  public Optional<UUID> lastTakeback(Payment payment) {
    return database
        .sql(
            """
            select id from provider_adjustment
             where practice_id = :practice and payer_id = :payer and reason in ('WO', '72')
               and entry_id is not null
             order by state = 'UNPOSTED', amount_cents > 0 desc, id desc limit 1
            """)
        .param("practice", payment.practice())
        .param("payer", payment.payer())
        .query(UUID.class)
        .optional();
  }

  @Override
  public long inReview() {
    return database
        .sql("select count(*) from provider_adjustment where state = 'REVIEW'")
        .query(Long.class)
        .single();
  }
}
