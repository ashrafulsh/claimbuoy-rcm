package io.claimbuoy.ledger.adapter.out.jdbc;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.claimbuoy.ledger.application.ExceptionStore;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.Result;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.PostingStore.Waiting;
import io.claimbuoy.ledger.domain.posting.ByHand.Typed;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import io.claimbuoy.ledger.domain.posting.Reason;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcExceptionStore implements ExceptionStore {

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String ROW =
      """
      select problem.*, payment.payer_id, payment.trace_no, payment.payment_date,
             payment.total_cents, payment.claim_count, payment.state as payment_state,
             payer.name as payer_name, claim.position, claim.attempt, claim.payload,
             claim.claim_id as chosen_claim,
             coalesce(claim.payload ->> 'pcn', entry.reference) as number
        from posting_exception problem
        join remit_posting payment on payment.remittance_id = problem.remittance_id
        left join payer_ref payer on payer.payer_id = payment.payer_id
        left join remit_claim_posting claim on claim.id = problem.remit_claim_posting_id
        left join provider_adjustment entry on entry.id = problem.provider_adjustment_id
      """;
  private static final String FOUND_LATER =
      """
        from posting_exception problem
        join remit_posting payment on payment.remittance_id = problem.remittance_id
        join remit_claim_posting claim on claim.id = problem.remit_claim_posting_id
        join claim_pcn_ref number
          on number.pcn = claim.payload ->> 'pcn' and number.practice_id = problem.practice_id
        join claim_ref ours on ours.claim_id = number.claim_id and ours.payer_id = payment.payer_id
       where problem.state = 'OPEN' and problem.reason = 'CLAIM_NOT_FOUND'
         and problem.created_at > now() - make_interval(secs => :patience)
      """;
  private static final String ORIGINAL_FOUND =
      """
        from posting_exception problem
        join remit_claim_posting back on back.id = problem.remit_claim_posting_id
      """
          + JdbcReversalStore.ORIGINALS
          + """
             where problem.state = 'OPEN'
               and problem.reason in ('REVERSAL', 'REVERSAL_WITHOUT_ORIGINAL', 'HELD_BY_CHECK')
               and back.payload ->> 'status' = '22'
               and not coalesce(problem.detail -> 'codes' @> '["FAILED"]', false)
               and
            """
          + JdbcReversalStore.OPPOSITE
          + " and "
          + JdbcReversalStore.BEFORE;

  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  private record Detail(
      @JsonInclude(JsonInclude.Include.NON_NULL) List<String> codes,
      Map<Integer, UUID> lines,
      String note,
      List<Typed> typed,
      List<Typed> file) {}

  private final JdbcClient database;
  private final JdbcTemplate batches;

  JdbcExceptionStore(JdbcClient database, JdbcTemplate batches) {
    this.database = database;
    this.batches = batches;
  }

  @Override
  public List<Group> groups(UUID practice) {
    return database
        .sql(
            """
            select reason, count(*) as rows, sum(amount_cents) as cents, min(created_at) as oldest
              from posting_exception
             where practice_id = :practice and state = 'OPEN'
             group by reason order by min(created_at), reason
             limit 100
            """)
        .param("practice", practice)
        .query(
            (row, number) ->
                new Group(
                    Reason.valueOf(row.getString("reason")),
                    row.getLong("rows"),
                    row.getLong("cents"),
                    instant(row, "oldest")))
        .list();
  }

  @Override
  public List<Row> page(Wanted wanted, Place after, int most) {
    return database
        .sql(
            ROW
                + """
                 where problem.practice_id = :practice and problem.state = 'OPEN'
                   and (cast(:reason as text) is null or problem.reason = :reason)
                   and (cast(:remittance as uuid) is null or problem.remittance_id = :remittance)
                   and (cast(:at as timestamptz) is null
                        or (problem.created_at, problem.id)
                             > (cast(:at as timestamptz), cast(:id as uuid)))
                 order by problem.created_at, problem.id
                 limit :most
                """)
        .param("practice", wanted.practice())
        .param("reason", wanted.reason() == null ? null : wanted.reason().name())
        .param("remittance", wanted.remittance())
        .param("at", after == null ? null : after.at().atOffset(ZoneOffset.UTC))
        .param("id", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> row(row))
        .list();
  }

  @Override
  public Optional<Known> find(UUID id) {
    return one(id, "");
  }

  @Override
  public Optional<Known> hold(UUID id) {
    return one(id, " for update of problem");
  }

  private Optional<Known> one(UUID id, String lock) {
    return database
        .sql(ROW + " where problem.id = :id" + lock)
        .param("id", id)
        .query((row, number) -> known(row))
        .optional();
  }

  @Override
  public List<UUID> foundLater(Duration patience, int most) {
    return database
        .sql(
            "select problem.remittance_id "
                + FOUND_LATER
                + " union select problem.remittance_id "
                + ORIGINAL_FOUND
                + " limit :most")
        .param("patience", patience.toSeconds())
        .param("most", most)
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Known> holdFoundLater(UUID remittance, Duration patience, int most) {
    return database
        .sql(
            ROW
                + " where problem.id in (select problem.id "
                + FOUND_LATER
                + " and problem.remittance_id = :remittance union select problem.id "
                + ORIGINAL_FOUND
                + """
                     and problem.remittance_id = :remittance)
                   and problem.state = 'OPEN'
                 order by problem.id
                 limit :most
                   for update of problem skip locked
                """)
        .param("patience", patience.toSeconds())
        .param("remittance", remittance)
        .param("most", most)
        .query((row, number) -> known(row))
        .list();
  }

  @Override
  public List<Known> holdReplaced(UUID remittance, UUID after, int most) {
    return database
        .sql(
            ROW
                + """
                 where problem.remittance_id = :remittance and problem.state = 'OPEN'
                   and problem.reason = 'ALREADY_DECIDED' and problem.id > :after
                   and exists (
                     select from remit_claim_posting back
                      where back.remittance_id = :remittance and back.claim_id = claim.claim_id
                        and back.reverses_posting_id is not null)
                 order by problem.id
                 limit :most
                   for update of problem
                """)
        .param("remittance", remittance)
        .param("after", after)
        .param("most", most)
        .query((row, number) -> known(row))
        .list();
  }

  @Override
  public List<Candidate> candidates(
      UUID practice, UUID payer, String number, Collection<Long> charges, int most) {
    return database
        .sql(
            """
            with found as (
              select claim_id from claim_pcn_ref
               where practice_id = :practice and starts_with(pcn, cast(:number as text))
               union
              select line.claim_id
                from account_balance balance
                join claim_line_ref line on line.charge_line_id = balance.charge_line_id
               where cast(:number as text) is null
                 and balance.practice_id = :practice and balance.account_code = 1100
                 and balance.payer_id = :payer and balance.balance_cents = any(:charges))
            select claim.claim_id, sent.pcn, account.number, sum(line.charge_cents) as charge,
                   sum(coalesce(balance.balance_cents, 0)) as open, min(balance.service_date) as day
              from found
              join claim_ref claim on claim.claim_id = found.claim_id
              join claim_line_ref line on line.claim_id = claim.claim_id
              join patient_account account on account.patient_id = claim.patient_id
              left join account_balance balance
                on balance.account_code = 1100
               and balance.dim_key = line.charge_line_id || ':' || claim.payer_id
              left join lateral (
                select pcn from claim_pcn_ref
                 where claim_id = claim.claim_id order by seq desc limit 1) sent on true
             where claim.practice_id = :practice and claim.payer_id = :payer
             group by claim.claim_id, sent.pcn, account.number
             order by day desc nulls last, claim.claim_id
             limit :most
            """)
        .param("practice", practice)
        .param("payer", payer)
        .param("number", number)
        .param("charges", charges.toArray(Long[]::new))
        .param("most", most)
        .query(
            (row, at) ->
                new Candidate(
                    row.getObject("claim_id", UUID.class),
                    row.getString("pcn"),
                    row.getString("number"),
                    row.getObject("day", LocalDate.class),
                    row.getLong("charge"),
                    row.getLong("open")))
        .list();
  }

  @Override
  public Map<UUID, Booking> booked(Collection<UUID> claims) {
    Map<UUID, Booking> booked = new HashMap<>();
    database
        .sql(
            """
            select charge_line_id,
                   coalesce(sum(amount_cents) filter (where account_code in (1020, 2100)), 0)
                     as paid,
                   coalesce(sum(amount_cents) filter (where account_code = 4100), 0) as contract,
                   coalesce(sum(amount_cents) filter (where account_code = 4110), 0) as government,
                   coalesce(sum(amount_cents) filter (where account_code = 1200), 0) as patient
              from journal_line
             where claim_id = any(:claims) and charge_line_id is not null
               and remittance_id is not null
             group by charge_line_id
            """)
        .param("claims", claims.toArray(UUID[]::new))
        .query(
            row -> {
              booked.put(
                  row.getObject("charge_line_id", UUID.class),
                  new Booking(
                      row.getLong("paid"),
                      row.getLong("contract"),
                      row.getLong("government"),
                      row.getLong("patient")));
            });
    return booked;
  }

  @Override
  public void keepOpen(List<StillOpen> exceptions) {
    batches.batchUpdate(
        "update posting_exception set reason = ?, detail = ?::jsonb where id = ?",
        exceptions.stream()
            .map(
                one ->
                    new Object[] {
                      one.reason().name(),
                      JSON.writeValueAsString(
                          new Detail(one.codes(), one.lines(), null, null, null)),
                      one.exception()
                    })
            .toList());
    batches.batchUpdate(
        "update remit_claim_posting set claim_id = ? where id = ? and state = 'PARKED'",
        exceptions.stream().map(one -> new Object[] {one.claim(), one.claimPosting()}).toList());
  }

  @Override
  public void solve(UUID remittance, List<Solved> exceptions, List<Result> results) {
    UUID actor = TenantContext.require().actor();
    only(
        exceptions.size(),
        batches.batchUpdate(
            """
            update posting_exception
               set state = 'SOLVED', solved_at = now(), solved_by = ?, solution = ?,
                   detail = detail || ?::jsonb
             where id = ? and state = 'OPEN'
            """,
            exceptions.stream()
                .map(
                    one ->
                        new Object[] {
                          actor,
                          one.solution(),
                          JSON.writeValueAsString(
                              new Detail(null, null, one.note(), one.typed(), one.figures())),
                          one.exception()
                        })
                .toList()));
    only(
        results.size(),
        batches.batchUpdate(
            """
            update remit_claim_posting
               set state = ?, claim_id = ?, entry_id = coalesce(?, entry_id), charge_lines = ?,
                   decided_lines = ?,
                   posted_seq = case when ? then nextval('ledger_order_seq') end
             where id = ? and state = 'PARKED'
            """,
            results.stream()
                .map(
                    one ->
                        new Object[] {
                          one.state().name(),
                          one.claim(),
                          one.entry(),
                          one.chargeLines().toArray(UUID[]::new),
                          one.decidedLines().toArray(UUID[]::new),
                          one.state() != ClaimState.CANCELLED,
                          one.id()
                        })
                .toList()));
    database
        .sql(
            """
            update remit_posting set posted = posted + :rows, parked = parked - :rows
             where remittance_id = :remittance
            """)
        .param("rows", results.size())
        .param("remittance", remittance)
        .update();
    close(database, List.of(remittance));
  }

  static void close(JdbcClient database, Collection<UUID> remittances) {
    database
        .sql(
            """
            update remit_posting payment set state = 'POSTED', state_at = now()
             where payment.remittance_id = any(:remittances)
               and payment.state = 'POSTED_WITH_EXCEPTIONS'
               and not exists (
                 select from posting_exception problem
                  where problem.remittance_id = payment.remittance_id and problem.state = 'OPEN')
            """)
        .param("remittances", remittances.toArray(UUID[]::new))
        .update();
  }

  private static void only(int wanted, int[] changed) {
    if (changed.length != wanted || Arrays.stream(changed).anyMatch(rows -> rows != 1)) {
      throw new IllegalStateException("an exception was solved by somebody else");
    }
  }

  private static Known known(ResultSet row) throws SQLException {
    UUID posting = row.getObject("remit_claim_posting_id", UUID.class);
    return new Known(
        row(row),
        new Payment(
            row.getObject("remittance_id", UUID.class),
            row.getObject("practice_id", UUID.class),
            row.getObject("payer_id", UUID.class),
            row.getString("trace_no"),
            row.getObject("payment_date", LocalDate.class),
            row.getLong("total_cents"),
            row.getInt("claim_count"),
            State.valueOf(row.getString("payment_state"))),
        posting == null
            ? null
            : new Waiting(
                posting,
                row.getInt("position"),
                row.getInt("attempt"),
                JSON.readValue(row.getString("payload"), PaidClaim.class)),
        row.getObject("chosen_claim", UUID.class),
        Objects.requireNonNullElse(detail(row).lines(), Map.of()));
  }

  private static Row row(ResultSet row) throws SQLException {
    return new Row(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("remittance_id", UUID.class),
        Reason.valueOf(row.getString("reason")),
        Objects.requireNonNullElse(detail(row).codes(), List.of()),
        row.getLong("amount_cents"),
        row.getString("state").equals("SOLVED"),
        row.getString("solution"),
        instant(row, "created_at"),
        instant(row, "solved_at"),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getString("payer_name"),
        row.getString("number"));
  }

  private static Detail detail(ResultSet row) throws SQLException {
    return JSON.readValue(row.getString("detail"), Detail.class);
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    OffsetDateTime at = row.getObject(column, OffsetDateTime.class);
    return at == null ? null : at.toInstant();
  }
}
