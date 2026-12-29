package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingReads;
import io.claimbuoy.ledger.application.PostingStore.ClaimState;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.domain.posting.PaidClaim;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPostingReads implements PostingReads {

  static final String BOOKED = "('POSTED', 'POSTED_WITH_EXCEPTIONS', 'POSTED_WITH_DIFFERENCE')";
  private static final String WITHOUT_DEPOSIT =
      " payment.deposit_id is null and payment.total_cents > 0 and payment.state in " + BOOKED;
  private static final String SHOWN =
      """
      select payment.*, payer.name as payer_name, deposit.deposit_date
        from remit_posting payment
        left join payer_ref payer on payer.payer_id = payment.payer_id
        left join deposit on deposit.id = payment.deposit_id
      """;

  private final JdbcClient database;

  JdbcPostingReads(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<ClaimBlock> ofClaim(UUID practice, UUID claim, int most) {
    return database
        .sql(
            """
            select claim.id, claim.state, claim.payload, file.remittance_id, file.trace_no,
                   file.payment_date, problem.id as waits_as,
                   case when claim.is_back then 'REVERSAL'
                        when claim.file >= min(claim.file) filter (where claim.is_back) over ()
                             and row_number() over (
                               partition by claim.is_back order by claim.file, claim.position) > 1
                          then 'CORRECTION'
                        else 'DECISION' end as role
              from (
                select posting.*, posting.payload ->> 'status' = '22' as is_back,
                       dense_rank() over (
                         order by paid.payment_date, paid.created_at, paid.remittance_id) as file
                  from remit_claim_posting posting
                  join remit_posting paid on paid.remittance_id = posting.remittance_id
                 where posting.claim_id = :claim and posting.practice_id = :practice) claim
              join remit_posting file on file.remittance_id = claim.remittance_id
              left join posting_exception problem
                on problem.remit_claim_posting_id = claim.id and problem.state = 'OPEN'
             order by file.payment_date, claim.posted_seq nulls last, claim.position
             limit :most
            """)
        .param("claim", claim)
        .param("practice", practice)
        .param("most", most)
        .query(
            (row, number) ->
                new ClaimBlock(
                    row.getObject("id", UUID.class),
                    row.getObject("remittance_id", UUID.class),
                    row.getString("trace_no"),
                    row.getObject("payment_date", LocalDate.class),
                    Role.valueOf(row.getString("role")),
                    ClaimState.valueOf(row.getString("state")),
                    JsonMapper.shared().readValue(row.getString("payload"), PaidClaim.class),
                    row.getObject("waits_as", UUID.class)))
        .list();
  }

  @Override
  public Optional<Shown> find(UUID remittance) {
    return database
        .sql(SHOWN + " where payment.remittance_id = :remittance")
        .param("remittance", remittance)
        .query((row, number) -> shown(row))
        .optional();
  }

  @Override
  public List<Shown> page(UUID practice, LocalDate lateUntil, Place after, int most) {
    return database
        .sql(
            SHOWN
                + " where payment.practice_id = :practice"
                + (lateUntil == null
                    ? ""
                    : " and payment.payment_date <= :until and" + WITHOUT_DEPOSIT)
                + """
                   and (cast(:day as date) is null
                        or (payment.payment_date, payment.remittance_id)
                             < (cast(:day as date), cast(:id as uuid)))
                 order by payment.payment_date desc, payment.remittance_id desc
                 limit :most
                """)
        .param("practice", practice)
        .param("until", lateUntil)
        .param("day", after == null ? null : after.day())
        .param("id", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  @Override
  public List<Shown> candidates(
      UUID practice, long cents, String reference, LocalDate day, int most) {
    return database
        .sql(
            SHOWN
                + """
                 where payment.practice_id = :practice and payment.total_cents = :cents and
                """
                + WITHOUT_DEPOSIT
                + """
                 order by payment.trace_no = :reference desc,
                          abs(payment.payment_date - cast(:day as date)), payment.remittance_id
                 limit :most
                """)
        .param("practice", practice)
        .param("cents", cents)
        .param("reference", reference)
        .param("day", day)
        .param("most", most)
        .query((row, number) -> shown(row))
        .list();
  }

  @Override
  public long late(LocalDate until) {
    return database
        .sql(
            "select count(*) from remit_posting payment where payment.payment_date <= :until and"
                + WITHOUT_DEPOSIT)
        .param("until", until)
        .query(Long.class)
        .single();
  }

  private static Shown shown(ResultSet row) throws SQLException {
    return new Shown(
        row.getObject("remittance_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getString("payer_name"),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getLong("total_cents"),
        row.getInt("claim_count"),
        row.getInt("staged"),
        row.getInt("posted"),
        row.getInt("parked"),
        State.valueOf(row.getString("state")),
        row.getObject("deposit_date", LocalDate.class));
  }
}
