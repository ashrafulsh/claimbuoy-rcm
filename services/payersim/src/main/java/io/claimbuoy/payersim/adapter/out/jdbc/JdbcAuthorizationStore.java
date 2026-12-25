package io.claimbuoy.payersim.adapter.out.jdbc;

import io.claimbuoy.payersim.application.AuthorizationStore;
import io.claimbuoy.payersim.domain.Asked;
import io.claimbuoy.payersim.domain.Ruling;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAuthorizationStore implements AuthorizationStore {

  private static final String KNOWN =
      """
      select id, trace, route, member_id, services, created_at,
             case when pended_until > :now then 'PENDED' else state end as state
        from sim_auth where partner = :partner
      """;

  private final JdbcClient database;

  JdbcAuthorizationStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public boolean keep(
      String partner, Route route, Asked asked, Ruling.State state, Instant pendedUntil) {
    return database
            .sql(
                """
                insert into sim_auth
                       (partner, trace, route, member_id, services, state, pended_until)
                values (?, ?, ?, ?, ?, ?, ?)
                on conflict (partner, trace) do nothing
                """)
            .params(
                partner,
                asked.trace(),
                route.name(),
                asked.memberId(),
                asked.summary(),
                state.name(),
                pendedUntil == null ? null : Timestamp.from(pendedUntil))
            .update()
        == 1;
  }

  @Override
  public Known known(String partner, String trace, Instant now) {
    return database
        .sql(KNOWN + " and trace = :trace")
        .param("partner", partner)
        .param("trace", trace)
        .param("now", Timestamp.from(now))
        .query(JdbcAuthorizationStore::known)
        .single();
  }

  @Override
  public List<Known> last(String partner, Instant now) {
    return database
        .sql(KNOWN + " order by id desc limit 20")
        .param("partner", partner)
        .param("now", Timestamp.from(now))
        .query(JdbcAuthorizationStore::known)
        .list();
  }

  @Override
  public int decideNow(String partner, Instant now) {
    return database
        .sql(
            """
            with decided as (
              update sim_auth set pended_until = :now
               where partner = :partner and pended_until > :now returning route)
            select count(*) from decided where route = 'FHIR'
            """)
        .param("partner", partner)
        .param("now", Timestamp.from(now))
        .query(Integer.class)
        .single();
  }

  private static Known known(ResultSet row, int number) throws SQLException {
    return new Known(
        row.getString("trace"),
        Route.valueOf(row.getString("route")),
        row.getString("member_id"),
        row.getString("services"),
        Ruling.State.valueOf(row.getString("state")),
        "ZZA%07d".formatted(row.getLong("id")),
        row.getTimestamp("created_at").toInstant());
  }
}
