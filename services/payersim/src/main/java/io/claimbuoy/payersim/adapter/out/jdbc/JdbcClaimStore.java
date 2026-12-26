package io.claimbuoy.payersim.adapter.out.jdbc;

import io.claimbuoy.payersim.application.ClaimStore;
import io.claimbuoy.payersim.domain.Answers.Checked;
import io.claimbuoy.payersim.domain.Scenario;
import io.claimbuoy.payersim.domain.SentClaim;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcClaimStore implements ClaimStore {

  private final JdbcClient database;

  JdbcClaimStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<Checked> keep(String partner, UUID file, List<SentClaim> claims) {
    return database
        .sql(
            """
            with kept as (
              insert into sim_claim
                (file_id, partner, member_id, pcn, frequency, charge_cents, answer_state)
              select ?, ?, member_id, pcn, frequency, charge_cents,
                     case when is_refused_at_first and not exists (
                                 select from sim_claim before
                                  where before.partner = ? and before.member_id = sent.member_id)
                          then 'REFUSED' else 'WAITING' end
                from unnest(?::text[], ?::text[], ?::text[], ?::bigint[], ?::boolean[])
                     with ordinality
                     as sent (member_id, pcn, frequency, charge_cents, is_refused_at_first, place)
               order by place
              returning id, pcn, member_id, charge_cents, payer_ref, answer_state)
            select pcn, member_id, charge_cents, payer_ref, answer_state = 'REFUSED' as is_refused
              from kept order by id
            """)
        .params(
            file,
            partner,
            partner,
            claims.stream().map(SentClaim::memberId).toArray(String[]::new),
            claims.stream().map(SentClaim::pcn).toArray(String[]::new),
            claims.stream().map(SentClaim::frequency).toArray(String[]::new),
            claims.stream().map(SentClaim::chargeCents).toArray(Long[]::new),
            claims.stream()
                .map(one -> Scenario.of(one.memberId()) == Scenario.REFUSED_AT_FIRST)
                .toArray(Boolean[]::new))
        .query(JdbcClaimStore::checked)
        .list();
  }

  private static Checked checked(ResultSet row, int number) throws SQLException {
    return new Checked(
        row.getString("pcn"),
        row.getString("member_id"),
        row.getLong("charge_cents"),
        row.getString("payer_ref"),
        row.getBoolean("is_refused"));
  }

  @Override
  public Optional<Checked> newest(String partner, String memberId, String pcn) {
    return database
        .sql(
            """
            select pcn, member_id, charge_cents, payer_ref, answer_state = 'REFUSED' as is_refused
              from sim_claim
             where partner = ? and member_id = ? and pcn = ?
             order by id desc limit 1
            """)
        .params(partner, memberId, pcn)
        .query(JdbcClaimStore::checked)
        .optional();
  }

  @Override
  public List<Known> last(String partner) {
    return database
        .sql(
            """
            select payer_ref, member_id, pcn, frequency, charge_cents,
                   answer_state <> 'WAITING' as answered, received_at
              from sim_claim where partner = ? order by id desc limit 20
            """)
        .param(partner)
        .query(
            (row, number) ->
                new Known(
                    row.getString("payer_ref"),
                    row.getString("member_id"),
                    row.getString("pcn"),
                    row.getString("frequency"),
                    row.getLong("charge_cents"),
                    row.getBoolean("answered"),
                    row.getTimestamp("received_at").toInstant()))
        .list();
  }
}
