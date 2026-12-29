package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.LedgerTaskStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcLedgerTaskStore implements LedgerTaskStore {

  private static final String TASK =
      """
      select task.*, payer.name as payer_name, claim.claim_id, file.remittance_id,
             coalesce(sent.pcn, entry.reference, file.trace_no) as number
        from ledger_task task
        left join payer_ref payer on payer.payer_id = task.payer_id
        left join lateral (
          select claim_id from claim_ref
           where task.subject_type = 'CLAIM' and claim_id = task.subject_id
          union all
          select claim_id from claim_line_ref
           where task.subject_type = 'CHARGE_LINE' and charge_line_id = task.subject_id
           limit 1) claim on true
        left join lateral (
          select pcn from claim_pcn_ref
           where claim_id = claim.claim_id order by seq desc limit 1) sent on true
        left join provider_adjustment entry on entry.id = task.subject_id
        left join remit_posting file
          on file.remittance_id = coalesce(entry.remittance_id, task.subject_id)
      """;
  private static final String ENTRY =
      """
      select entry.*, file.trace_no, file.payment_date, payer.name as payer_name,
             back.claim_id, back.pcn
        from provider_adjustment entry
        join remit_posting file on file.remittance_id = entry.remittance_id
        left join payer_ref payer on payer.payer_id = entry.payer_id
        left join remit_claim_posting back on back.id = entry.linked_posting_id
      """;

  private final JdbcClient database;

  JdbcLedgerTaskStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<Task> tasks(UUID practice, TaskKind kind, TaskState state, UUID after, int most) {
    return database
        .sql(
            TASK
                + """
                   where task.practice_id = :practice and task.state = :state
                     and (cast(:kind as text) is null or task.kind = :kind)
                     and (task.due_on is null or task.due_on <= current_date or task.state = 'DONE')
                     and (cast(:after as uuid) is null or task.id > :after)
                   order by task.id
                   limit :most
                  """)
        .param("practice", practice)
        .param("state", state.name())
        .param("kind", kind == null ? null : kind.name())
        .param("after", after)
        .param("most", most)
        .query((row, number) -> task(row))
        .list();
  }

  @Override
  public Optional<Task> hold(UUID task) {
    return database
        .sql(TASK + " where task.id = :id for update of task")
        .param("id", task)
        .query((row, number) -> task(row))
        .optional();
  }

  private static Task task(ResultSet row) throws SQLException {
    return new Task(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        TaskKind.valueOf(row.getString("kind")),
        TaskState.valueOf(row.getString("state")),
        row.getString("payer_name"),
        row.getObject("due_on", LocalDate.class),
        row.getObject("created_at", OffsetDateTime.class).toInstant(),
        row.getString("note"),
        row.getString("number"),
        row.getObject("claim_id", UUID.class),
        row.getObject("remittance_id", UUID.class));
  }

  @Override
  public void close(UUID task, String note) {
    database
        .sql(
            """
            with closed as (
              update ledger_task set state = 'DONE', note = :note, closed_by = :actor
               where id = :id and state = 'OPEN'
              returning kind, subject_id)
            update provider_adjustment entry set state = 'DONE'
              from closed
             where closed.kind = 'PROVIDER_LEVEL_REVIEW' and entry.id = closed.subject_id
               and entry.state = 'REVIEW'
            """)
        .param("id", task)
        .param("note", note)
        .param("actor", TenantContext.require().actor())
        .update();
  }

  @Override
  public List<Entry> entries(UUID practice, EntryState state, UUID before, int most) {
    return database
        .sql(
            ENTRY
                + """
                   where entry.practice_id = :practice
                     and (cast(:state as text) is null or entry.state = :state)
                     and (cast(:before as uuid) is null or entry.id < :before)
                   order by entry.id desc
                   limit :most
                  """)
        .param("practice", practice)
        .param("state", state == null ? null : state.name())
        .param("before", before)
        .param("most", most)
        .query((row, number) -> entry(row))
        .list();
  }

  @Override
  public Optional<Entry> holdEntry(UUID entry) {
    return database
        .sql(ENTRY + " where entry.id = :id for update of entry")
        .param("id", entry)
        .query((row, number) -> entry(row))
        .optional();
  }

  private static Entry entry(ResultSet row) throws SQLException {
    return new Entry(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("remittance_id", UUID.class),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getString("payer_name"),
        row.getString("reason"),
        row.getString("reference"),
        row.getLong("amount_cents"),
        EntryState.valueOf(row.getString("state")),
        row.getObject("claim_id", UUID.class),
        row.getString("pcn"));
  }

  @Override
  public boolean link(UUID entry, String payerClaimNumber) {
    return database
            .sql(
                """
                update provider_adjustment entry
                   set state = 'LINKED', linked_posting_id = back.id
                  from (
                    select claim.id
                      from provider_adjustment mine
                      join remit_claim_posting claim
                        on claim.practice_id = mine.practice_id and claim.pccn = :number
                       and claim.payload ->> 'status' = '22' and claim.state <> 'UNPOSTED'
                      join remit_posting file
                        on file.remittance_id = claim.remittance_id
                       and file.payer_id = mine.payer_id
                     where mine.id = :entry
                     order by file.payment_date, file.created_at, claim.position
                     limit 1) back
                 where entry.id = :entry
                """)
            .param("entry", entry)
            .param("number", payerClaimNumber)
            .update()
        == 1;
  }

  @Override
  public void reviewed(UUID entry, String note) {
    database
        .sql(
            """
            with closed as (
              update ledger_task set state = 'DONE', note = :note, closed_by = :actor
               where kind = 'PROVIDER_LEVEL_REVIEW' and subject_id = :entry and state = 'OPEN')
            update provider_adjustment set state = 'DONE' where id = :entry and state = 'REVIEW'
            """)
        .param("entry", entry)
        .param("note", note)
        .param("actor", TenantContext.require().actor())
        .update();
  }
}
