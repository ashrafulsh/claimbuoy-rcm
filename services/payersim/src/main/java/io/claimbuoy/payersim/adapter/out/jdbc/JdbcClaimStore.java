package io.claimbuoy.payersim.adapter.out.jdbc;

import io.claimbuoy.payersim.application.ClaimStore;
import io.claimbuoy.payersim.domain.SentClaim;
import java.util.List;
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
  public void keep(String partner, UUID file, List<SentClaim> claims) {
    database
        .sql(
            """
            insert into sim_claim (file_id, partner, member_id, pcn, frequency, charge_cents)
            select ?, ?, member_id, pcn, frequency, charge_cents
              from unnest(?::text[], ?::text[], ?::text[], ?::bigint[]) with ordinality
                   as sent (member_id, pcn, frequency, charge_cents, place)
             order by place
            """)
        .params(
            file,
            partner,
            claims.stream().map(SentClaim::memberId).toArray(String[]::new),
            claims.stream().map(SentClaim::pcn).toArray(String[]::new),
            claims.stream().map(SentClaim::frequency).toArray(String[]::new),
            claims.stream().map(SentClaim::chargeCents).toArray(Long[]::new))
        .update();
  }

  @Override
  public List<Known> last(String partner) {
    return database
        .sql(
            """
            select payer_ref, member_id, pcn, frequency, charge_cents,
                   answer_state = 'ANSWERED' as answered, received_at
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
