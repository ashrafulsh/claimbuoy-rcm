package io.claimbuoy.ledger.adapter.out.jdbc;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.claimbuoy.ledger.application.ReversalStore;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Move;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Reversal.Original;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcReversalStore implements ReversalStore {

  static final String ORIGINALS =
      """
        join remit_posting file on file.remittance_id = back.remittance_id
       cross join lateral (
             select array(
               select id from remit_claim_posting
                where practice_id = back.practice_id and pccn = back.pccn
                union all
               select id from remit_claim_posting
                where practice_id = back.practice_id and pcn = back.pcn) as ids
             offset 0) same
        join remit_claim_posting first on first.id = any(same.ids)
        join remit_posting paid
          on paid.remittance_id = first.remittance_id and paid.payer_id = file.payer_id
         and paid.state <> 'UNPOSTING'
         and first.payload ->> 'status' <> '22'
         and (first.state in ('POSTED', 'NO_MONEY')
              or (first.state = 'PARKED' and (first.payload ->> 'paidCents')::bigint > 0
                  and exists (
                    select from posting_exception waiting
                     where waiting.remit_claim_posting_id = first.id and waiting.state = 'OPEN')))
      """;
  static final String OPPOSITE =
      " (first.payload ->> 'paidCents')::bigint = -(back.payload ->> 'paidCents')::bigint ";
  static final String BEFORE =
      """
       (case when first.remittance_id = back.remittance_id then first.position < back.position
             else (paid.payment_date, paid.created_at) < (file.payment_date, file.created_at) end)
      """;

  private static final JsonMapper JSON = JsonMapper.shared();

  private record Booked(UUID posting, UUID entry, JournalLine line) {}

  private record Part(
      UUID chargeLine, UUID entry, EntryKind kind, long order, long left, JournalLine line) {}

  private final JdbcClient database;
  private final JdbcTemplate batches;

  JdbcReversalStore(JdbcClient database, JdbcTemplate batches) {
    this.database = database;
    this.batches = batches;
  }

  @Override
  public List<Found> originals(Collection<UUID> reversals, boolean isAnyAmount) {
    return database
        .sql(
            """
            select back.id as reversal, first.id, first.state = 'PARKED' as parked, first.claim_id,
                   first.payload, first.charge_lines, first.decided_lines,
                   coalesce(first.posted_seq, 0) as posted_seq, paid.payment_date, paid.trace_no,
                   first.remittance_id = back.remittance_id as same_file,
                   coalesce(first.pccn = back.pccn, false) as same_number,
            """
                + BEFORE
                + """
                   as before,
                   exists (
                     select from remit_claim_posting decision
                      where decision.id = any(same.ids)
                        and decision.remittance_id = back.remittance_id
                        and decision.payload ->> 'status' <> '22') as has_new
              from remit_claim_posting back
            """
                + ORIGINALS
                + " where back.id = any(:reversals) and (:any or "
                + OPPOSITE
                + """
                   )
                 order by back.id, first.posted_seq desc nulls last, paid.payment_date desc,
                          paid.created_at desc, first.position desc
                """)
        .param("reversals", reversals.toArray(UUID[]::new))
        .param("any", isAnyAmount)
        .query((row, number) -> found(row))
        .list();
  }

  private static Found found(ResultSet row) throws SQLException {
    return new Found(
        row.getObject("reversal", UUID.class),
        new Original(
            row.getObject("id", UUID.class),
            row.getBoolean("parked"),
            row.getBoolean("before"),
            row.getBoolean("same_file"),
            row.getBoolean("same_number")),
        row.getBoolean("has_new"),
        row.getObject("claim_id", UUID.class),
        JSON.readValue(row.getString("payload"), PaidClaim.class),
        ids(row, "charge_lines"),
        ids(row, "decided_lines"),
        row.getLong("posted_seq"),
        row.getObject("payment_date", LocalDate.class),
        row.getString("trace_no"));
  }

  private static List<UUID> ids(ResultSet row, String column) throws SQLException {
    return Arrays.asList((UUID[]) row.getArray(column).getArray());
  }

  @Override
  public void holdExceptions(Collection<UUID> postings) {
    hold("posting_exception where state = 'OPEN' and remit_claim_posting_id", postings);
  }

  @Override
  public void holdPostings(Collection<UUID> postings) {
    hold("remit_claim_posting where id", postings);
  }

  private void hold(String rowsWithId, Collection<UUID> ids) {
    database
        .sql("select id from " + rowsWithId + " = any(:ids) order by id for update")
        .param("ids", ids.toArray(UUID[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public Map<UUID, Entries> entries(Collection<UUID> postings) {
    Map<UUID, List<Booked>> booked =
        database
            .sql(
                """
                with recursive standing as (
                  (select distinct on (source_id) source_id, id, 0 as step
                     from journal_entry
                    where source_type = 'CLAIM_POSTING' and source_id = any(:postings)
                    order by source_id, posted_seq desc)
                   union all
                  select standing.source_id, again.id, standing.step + 1
                    from standing
                    join journal_entry back on back.reverses_entry_id = standing.id
                    join journal_entry again on again.reverses_entry_id = back.id)
                select entry.source_id, newest.id as newest_entry, line.*
                  from journal_entry entry
                  join journal_line line on line.entry_id = entry.id
                  join (select distinct on (source_id) source_id, id from standing
                         order by source_id, step desc) newest on newest.source_id = entry.source_id
                 where entry.source_type = 'CLAIM_POSTING' and entry.source_id = any(:postings)
                 order by entry.posted_seq desc, line.no
                """)
            .param("postings", postings.toArray(UUID[]::new))
            .query(
                (row, number) ->
                    new Booked(
                        row.getObject("source_id", UUID.class),
                        row.getObject("newest_entry", UUID.class),
                        JdbcJournalStore.line(row)))
            .list()
            .stream()
            .collect(groupingBy(Booked::posting));
    Map<UUID, Entries> entries = new HashMap<>();
    booked.forEach(
        (posting, lines) ->
            entries.put(
                posting,
                new Entries(lines.getFirst().entry(), lines.stream().map(Booked::line).toList())));
    return entries;
  }

  @Override
  public Map<UUID, List<Later>> laterMoves(Map<UUID, Long> orderOfLine) {
    List<UUID> lines = List.copyOf(orderOfLine.keySet());
    Map<List<UUID>, List<Part>> parts =
        database
            .sql(
                """
                select entry.kind, entry.posted_seq, line.*,
                       sum(line.amount_cents) filter (where line.amount_cents > 0)
                           over (partition by line.entry_id, line.charge_line_id)
                         - coalesce((
                             select sum(undo.amount_cents) from line_undo undo
                              where undo.undoes_entry_id = entry.id
                                and undo.charge_line_id = line.charge_line_id
                                and undo.reversed_by_entry is null), 0) as left_cents
                  from unnest(:lines::uuid[], :orders::bigint[]) as wanted (line, after)
                  join journal_line line on line.charge_line_id = wanted.line
                  join journal_entry entry
                    on entry.id = line.entry_id and entry.kind in ('TRANSFER', 'WRITE_OFF')
                   and entry.posted_seq > wanted.after
                 order by entry.posted_seq, line.no
                """)
            .param("lines", lines.toArray(UUID[]::new))
            .param("orders", lines.stream().map(orderOfLine::get).toArray(Long[]::new))
            .query(
                (row, number) ->
                    new Part(
                        row.getObject("charge_line_id", UUID.class),
                        row.getObject("entry_id", UUID.class),
                        EntryKind.valueOf(row.getString("kind")),
                        row.getLong("posted_seq"),
                        row.getLong("left_cents"),
                        JdbcJournalStore.line(row)))
            .list()
            .stream()
            .filter(part -> part.left() > 0)
            .collect(
                groupingBy(
                    part -> List.of(part.entry(), part.chargeLine()),
                    LinkedHashMap::new,
                    toList()));
    return parts.values().stream()
        .map(
            of ->
                new Later(
                    of.getFirst().order(),
                    new Move(
                        of.getFirst().entry(),
                        of.getFirst().kind(),
                        of.getFirst().chargeLine(),
                        of.getFirst().left(),
                        of.stream().map(Part::line).toList())))
        .collect(groupingBy(later -> later.move().chargeLine()));
  }

  @Override
  public void undone(List<Undone> moves) {
    UUID tenant = tenant();
    batches.batchUpdate(
        """
        insert into line_undo
          (id, tenant_id, practice_id, charge_line_id, undoes_entry_id, amount_cents, cause_type,
           cause_id, cause_attempt, auto, entry_id)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, true, ?)
        """,
        moves.stream()
            .map(
                one ->
                    new Object[] {
                      one.id(),
                      tenant,
                      one.practice(),
                      one.move().chargeLine(),
                      one.move().entry(),
                      one.move().leftCents(),
                      one.causeType(),
                      one.cause(),
                      one.attempt(),
                      one.entry()
                    })
            .toList());
    List<Undone> writeOffs =
        moves.stream().filter(one -> one.move().kind() == EntryKind.WRITE_OFF).toList();
    if (!writeOffs.isEmpty()) {
      database
          .sql(
              """
              insert into ledger_task (tenant_id, practice_id, kind, subject_type, subject_id)
              select distinct :tenant::uuid, practice, 'WRITE_OFF_BACK', 'CHARGE_LINE', line
                from unnest(:practices::uuid[], :lines::uuid[]) as back (practice, line)
              on conflict (kind, subject_id) where state = 'OPEN' do nothing
              """)
          .param("tenant", tenant)
          .param("practices", writeOffs.stream().map(Undone::practice).toArray(UUID[]::new))
          .param(
              "lines", writeOffs.stream().map(one -> one.move().chargeLine()).toArray(UUID[]::new))
          .update();
    }
  }

  @Override
  public void reversed(Collection<UUID> postings) {
    only(
        postings,
        database
            .sql(
                """
                update remit_claim_posting set state = 'REVERSED'
                 where id = any(:postings) and state in ('POSTED', 'NO_MONEY')
                """)
            .param("postings", postings.toArray(UUID[]::new))
            .update());
  }

  @Override
  public void restored(Collection<UUID> postings) {
    only(
        postings,
        database
            .sql(
                """
                update remit_claim_posting
                   set state = case when entry_id is null then 'NO_MONEY' else 'POSTED' end
                 where id = any(:postings) and state = 'REVERSED'
                """)
            .param("postings", postings.toArray(UUID[]::new))
            .update());
  }

  @Override
  public void cancelled(Collection<UUID> postings) {
    List<UUID> files =
        database
            .sql(
                """
                with gone as (
                  update remit_claim_posting set state = 'CANCELLED'
                   where id = any(:postings) and state = 'PARKED'
                  returning id, remittance_id),
                solved as (
                  update posting_exception
                     set state = 'SOLVED', solved_at = now(), solved_by = :actor,
                         solution = 'CANCELLED'
                   where remit_claim_posting_id = any(:postings) and state = 'OPEN'
                  returning id),
                counted as (
                  update remit_posting payment
                     set posted = posted + files.rows, parked = parked - files.rows
                    from (select remittance_id, count(*) as rows from gone group by 1) files
                   where payment.remittance_id = files.remittance_id)
                select gone.remittance_id from gone
                 where (select count(*) from solved) = cardinality(:postings)
                """)
            .param("postings", postings.toArray(UUID[]::new))
            .param("actor", TenantContext.require().actor())
            .query(UUID.class)
            .list();
    only(postings, files.size());
    JdbcExceptionStore.close(database, files);
  }

  private static void only(Collection<UUID> wanted, int changed) {
    if (changed != wanted.size()) {
      throw new IllegalStateException("another worker has taken back the same claim");
    }
  }

  @Override
  public void link(List<Link> links) {
    batches.batchUpdate(
        """
        update remit_claim_posting
           set reverses_posting_id = ?, cancels_posting_id = ?, note = ?
         where id = ?
        """,
        links.stream()
            .map(one -> new Object[] {one.reverses(), one.cancels(), one.note(), one.reversal()})
            .toList());
  }

  @Override
  public void lookAtCorrections(Collection<UUID> claims, Duration patience) {
    database
        .sql(
            """
            with looked as (
              select claim.*,
                     exists (
                       select from remit_claim_posting gone
                        cross join lateral unnest(gone.decided_lines) as line
                        where gone.claim_id = claim.claim_id and gone.state = 'REVERSED'
                          and not exists (
                            select from remit_claim_posting decision
                             where decision.claim_id = claim.claim_id
                               and decision.state in ('POSTED', 'NO_MONEY')
                               and line = any(decision.decided_lines)))
                     and '8' is distinct from (
                       select frequency from claim_pcn_ref
                        where claim_id = claim.claim_id order by seq desc limit 1) as waits
                from claim_ref claim where claim.claim_id = any(:claims)),
            closed as (
              update ledger_task set state = 'DONE'
               where kind = 'WAIT_CORRECTION' and state = 'OPEN'
                 and subject_id = any(array(select claim_id from looked where not waits)))
            insert into ledger_task
              (tenant_id, practice_id, kind, subject_type, subject_id, payer_id, due_on)
            select tenant_id, practice_id, 'WAIT_CORRECTION', 'CLAIM', claim_id, payer_id,
                   current_date + :days::integer
              from looked where waits
            on conflict (kind, subject_id) where state = 'OPEN' do nothing
            """)
        .param("claims", claims.toArray(UUID[]::new))
        .param("days", patience.toDays())
        .update();
  }

  @Override
  public Set<UUID> corrected(Collection<UUID> claims) {
    return Set.copyOf(
        database
            .sql(
                """
                with closed as (
                  update ledger_task set state = 'DONE'
                   where kind = 'WAIT_CORRECTION' and subject_id = any(:claims) and state = 'OPEN')
                select distinct claim_id from remit_claim_posting
                 where claim_id = any(:claims) and state = 'REVERSED'
                   and cardinality(decided_lines) > 0
                """)
            .param("claims", claims.toArray(UUID[]::new))
            .query(UUID.class)
            .list());
  }

  @Override
  public boolean mayOmitThePatientPart(UUID payer, LocalDate day) {
    return database
        .sql(
            """
            select coalesce(bool_or(omits_pr_in_reversal), false) from payer_rule_ref
             where payer_id = :payer and effective @> cast(:day as date)
            """)
        .param("payer", payer)
        .param("day", day)
        .query(Boolean.class)
        .single();
  }

  private static UUID tenant() {
    return TenantContext.require().tenant();
  }
}
