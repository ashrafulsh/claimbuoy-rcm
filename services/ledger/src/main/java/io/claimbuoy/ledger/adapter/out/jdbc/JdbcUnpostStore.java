package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.UnpostStore;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcUnpostStore implements UnpostStore {

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String ROW =
      """
      select claim.id, claim.attempt, claim.state as claim_state, claim.claim_id, claim.payload,
             claim.charge_lines, claim.decided_lines, claim.posted_seq, claim.reverses_posting_id,
             claim.cancels_posting_id, payment.*,
             (select detail ->> 'lines' from posting_exception problem
               where problem.remit_claim_posting_id = claim.id and problem.detail -> 'lines' is not null
               order by problem.created_at desc limit 1) as chosen
        from remit_claim_posting claim
        join remit_posting payment on payment.remittance_id = claim.remittance_id
      """;

  private final JdbcClient database;

  JdbcUnpostStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<Row> rows(Collection<UUID> postings) {
    return database
        .sql(ROW + " where claim.id = any(:postings)")
        .param("postings", postings.toArray(UUID[]::new))
        .query((row, number) -> row(row))
        .list();
  }

  @Override
  public List<Row> next(UUID remittance, int most) {
    return database
        .sql(
            ROW
                + """
                   where claim.remittance_id = :remittance and claim.state <> 'UNPOSTED'
                   order by claim.posted_seq desc nulls first, claim.position desc
                   limit :most
                  """)
        .param("remittance", remittance)
        .param("most", most)
        .query((row, number) -> row(row))
        .list();
  }

  private static Row row(ResultSet row) throws SQLException {
    String chosen = row.getString("chosen");
    return new Row(
        row.getObject("id", UUID.class),
        payment(row),
        row.getInt("attempt"),
        ClaimState.valueOf(row.getString("claim_state")),
        row.getObject("claim_id", UUID.class),
        JSON.readValue(row.getString("payload"), PaidClaim.class),
        chosen == null
            ? Map.of()
            : JSON.readValue(chosen, new TypeReference<Map<Integer, UUID>>() {}),
        ids(row, "charge_lines"),
        ids(row, "decided_lines"),
        row.getObject("posted_seq", Long.class),
        row.getObject("reverses_posting_id", UUID.class),
        row.getObject("cancels_posting_id", UUID.class));
  }

  private static Payment payment(ResultSet row) throws SQLException {
    return new Payment(
        row.getObject("remittance_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getLong("total_cents"),
        row.getInt("claim_count"),
        State.valueOf(row.getString("state")));
  }

  private static List<UUID> ids(ResultSet row, String column) throws SQLException {
    return Arrays.asList((UUID[]) row.getArray(column).getArray());
  }

  @Override
  public List<String> builtOnClaim(UUID posting) {
    return builtOn("mine.id = :subject", "later.id <> mine.id", posting);
  }

  @Override
  public List<String> builtOnFile(UUID remittance) {
    return builtOn(
        "mine.remittance_id = :subject", "later.remittance_id <> mine.remittance_id", remittance);
  }

  private List<String> builtOn(String mine, String others, UUID subject) {
    return database
        .sql(
            """
            select distinct file.trace_no
              from remit_claim_posting mine
              join lateral (
                select later.remittance_id
                  from remit_claim_posting later
                 where mine.state in ('POSTED', 'NO_MONEY', 'REVERSED')
                   and later.claim_id = any(array(
                         select line.claim_id from claim_line_ref line
                          where line.charge_line_id = any(mine.charge_lines)))
                   and later.state in ('POSTED', 'NO_MONEY', 'REVERSED')
                   and later.posted_seq > mine.posted_seq
                   and later.charge_lines && mine.charge_lines
                   and %2$s
                 union all
                select later.remittance_id
                  from remit_claim_posting later
                 where mine.state = 'CANCELLED' and later.cancels_posting_id = mine.id
                   and later.state = 'CANCELLED' and %2$s) later on true
              join remit_posting file on file.remittance_id = later.remittance_id
             where %1$s
             order by file.trace_no
             limit 20
            """
                .formatted(mine, others))
        .param("subject", subject)
        .query(String.class)
        .list();
  }

  @Override
  public List<String> settledBy(UUID remittance) {
    return database
        .sql(
            """
            select distinct file.trace_no
              from payer_carry_forward carried
              join remit_posting file on file.remittance_id = carried.closed_by_remittance
             where carried.opened_by_remittance = :remittance
               and carried.closed_by_remittance <> :remittance
             order by file.trace_no
             limit 20
            """)
        .param("remittance", remittance)
        .query(String.class)
        .list();
  }

  @Override
  public void parked(Row row, UUID entry) {
    int changed =
        database
            .sql(
                """
                with back as (
                  update remit_claim_posting
                     set state = 'PARKED', attempt = attempt + 1, charge_lines = '{}',
                         decided_lines = '{}', posted_seq = null, reverses_posting_id = null,
                         note = null, entry_id = coalesce(:entry::uuid, entry_id)
                   where id = :id and state in ('POSTED', 'NO_MONEY')
                  returning id, tenant_id, practice_id, remittance_id),
                waiting as (
                  insert into posting_exception
                    (tenant_id, practice_id, remit_claim_posting_id, remittance_id, reason, detail,
                     amount_cents)
                  select tenant_id, practice_id, id, remittance_id, 'UNPOSTED',
                         jsonb_strip_nulls(jsonb_build_object(
                           'codes', '[]'::jsonb, 'lines', :lines::jsonb)),
                         :cents
                    from back)
                update remit_posting payment
                   set posted = posted - 1, parked = parked + 1,
                       state = case when state = 'POSTED' then 'POSTED_WITH_EXCEPTIONS'
                                    else state end
                  from back where payment.remittance_id = back.remittance_id
                """)
            .param("id", row.id())
            .param("entry", entry)
            .param("lines", row.lines().isEmpty() ? null : JSON.writeValueAsString(row.lines()))
            .param("cents", row.file().paidCents())
            .update();
    only(1, changed);
  }

  @Override
  public List<UUID> holdExceptions(UUID remittance) {
    hold(
        """
        select id from posting_exception
         where remittance_id = :remittance and state = 'OPEN' order by id for update
        """,
        remittance);
    return database
        .sql(
            """
            select array(
              select distinct claim_id from remit_claim_posting
               where remittance_id = :remittance and claim_id is not null) as claims
            """)
        .param("remittance", remittance)
        .query((row, at) -> List.of((UUID[]) row.getArray("claims").getArray()))
        .single();
  }

  @Override
  public Optional<File> holdFile(UUID remittance) {
    hold(
        """
        select id from remit_claim_posting
         where remittance_id = :remittance order by id for update
        """,
        remittance);
    hold(
        "select remittance_id from remit_posting where remittance_id = :remittance for update",
        remittance);
    hold(
        """
        select id from payer_carry_forward
         where opened_by_remittance = :remittance order by id for update
        """,
        remittance);
    return database
        .sql(
            """
            select payment.*,
                   concat_ws(' ', state, posted, parked, (
                     select sum(attempt) || ' ' || coalesce(max(posted_seq), 0)
                       from remit_claim_posting claim
                      where claim.remittance_id = payment.remittance_id)) as seen
              from remit_posting payment where remittance_id = :remittance
            """)
        .param("remittance", remittance)
        .query(
            (row, number) ->
                new File(
                    payment(row),
                    row.getObject("deposit_id", UUID.class) != null,
                    row.getString("seen")))
        .optional();
  }

  private void hold(String rows, UUID remittance) {
    database
        .sql("select count(*) from (" + rows + ") as held")
        .param("remittance", remittance)
        .query(Long.class)
        .single();
  }

  @Override
  public void begin(UUID remittance, String reason) {
    only(
        1,
        database
            .sql(
                """
                update remit_posting
                   set state = 'UNPOSTING', state_at = now(), unpost_reason = :reason
                 where remittance_id = :remittance and deposit_id is null
                """)
            .param("remittance", remittance)
            .param("reason", reason)
            .update());
  }

  @Override
  public Optional<String> holdBegun(UUID remittance) {
    return database
        .sql(
            """
            select unpost_reason from remit_posting
             where remittance_id = :remittance and state = 'UNPOSTING' for update
            """)
        .param("remittance", remittance)
        .query(String.class)
        .optional();
  }

  @Override
  public void undone(Collection<UUID> postings) {
    database
        .sql(
            """
            update posting_exception
               set state = 'SOLVED', solved_at = now(), solution = 'FILE_UNPOSTED'
             where remit_claim_posting_id = any(:postings) and state = 'OPEN'
            """)
        .param("postings", postings.toArray(UUID[]::new))
        .update();
    only(
        postings.size(),
        database
            .sql(
                """
                update remit_claim_posting set state = 'UNPOSTED'
                 where id = any(:postings) and state <> 'UNPOSTED'
                """)
            .param("postings", postings.toArray(UUID[]::new))
            .update());
  }

  @Override
  public void back(Collection<UUID> cancelled) {
    database
        .sql(
            """
            with back as (
              update remit_claim_posting set state = 'PARKED'
               where id = any(:cancelled) and state = 'CANCELLED'
              returning id, remittance_id),
            waiting as (
              update posting_exception problem
                 set state = 'OPEN', solved_at = null, solved_by = null, solution = null
                from back
               where problem.id = (
                 select id from posting_exception last
                  where last.remit_claim_posting_id = back.id and last.solution = 'CANCELLED'
                  order by last.solved_at desc, last.id desc limit 1))
            update remit_posting payment
               set posted = posted - files.rows, parked = parked + files.rows,
                   state = case when state = 'POSTED' then 'POSTED_WITH_EXCEPTIONS' else state end
              from (select remittance_id, count(*) as rows from back group by 1) files
             where payment.remittance_id = files.remittance_id
            """)
        .param("cancelled", cancelled.toArray(UUID[]::new))
        .update();
  }

  @Override
  public void end(UUID remittance) {
    database
        .sql(
            """
            update remit_posting set state = 'UNPOSTED', state_at = now()
             where remittance_id = :remittance and state = 'UNPOSTING'
            """)
        .param("remittance", remittance)
        .update();
  }

  private static void only(int wanted, int changed) {
    if (changed != wanted) {
      throw new IllegalStateException(
          "another worker of " + TenantContext.require().tenant() + " has unposted the same");
    }
  }
}
