package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.InquiryStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcInquiryStore implements InquiryStore {

  private static final String SELECT =
      """
      select id, attempts, correlation_id, practice_id, partner_id, trace_no, request_file_id,
             response_file_id, state, coalesce(asked_until > now(), false) as is_being_asked
        from inquiry where kind = ? and\s\
      """;

  private final JdbcClient database;

  JdbcInquiryStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Optional<Inquiry> byTrace(Kind kind, String trace, int round) {
    return database
        .sql(SELECT + "trace_no = ? and round = ?")
        .params(kind.name(), trace, round)
        .query(JdbcInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<Inquiry> lastOf(Kind kind, UUID subject) {
    return database
        .sql(SELECT + "correlation_id = ? order by round desc limit 1")
        .params(kind.name(), subject)
        .query(JdbcInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<Inquiry> lastAnswered(Kind kind, UUID subject) {
    return database
        .sql(SELECT + "correlation_id = ? and state = 'ANSWERED' order by answered_at desc limit 1")
        .params(kind.name(), subject)
        .query(JdbcInquiryStore::inquiry)
        .optional();
  }

  @Override
  public List<Inquiry> lastOfTraces(Kind kind, UUID partner, Set<String> traces) {
    return database
        .sql(
            """
            select distinct on (trace_no) id, attempts, correlation_id, practice_id, partner_id, trace_no,
                   request_file_id, response_file_id, state, false as is_being_asked
              from inquiry
             where kind = ? and partner_id = ? and trace_no = any(?)
             order by trace_no, round desc
            """)
        .params(kind.name(), partner, traces.toArray(String[]::new))
        .query(JdbcInquiryStore::inquiry)
        .list();
  }

  @Override
  public Optional<UUID> open(
      Kind kind, UUID partner, UUID practice, String trace, int round, UUID subject) {
    return database
        .sql(
            """
            insert into inquiry
              (tenant_id, practice_id, partner_id, kind, trace_no, round, correlation_id)
            values (:tenant, :practice, :partner, :kind, :trace, :round, :subject)
            on conflict (tenant_id, trace_no, round) do nothing returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", practice)
        .param("partner", partner)
        .param("kind", kind.name())
        .param("trace", trace)
        .param("round", round)
        .param("subject", subject)
        .query(UUID.class)
        .optional();
  }

  @Override
  public void written(UUID id, UUID request) {
    database
        .sql("update inquiry set request_file_id = ? where id = ?")
        .params(request, id)
        .update();
  }

  @Override
  public boolean claim(UUID id, Duration time) {
    return database
            .sql(
                """
                update inquiry set asked_until = now() + make_interval(secs => ?)
                 where id = ? and state <> 'ANSWERED'
                   and (asked_until is null or asked_until <= now())
                """)
            .params(time.toSeconds(), id)
            .update()
        == 1;
  }

  @Override
  public void release(UUID id) {
    database.sql("update inquiry set asked_until = null where id = ?").param(id).update();
  }

  @Override
  public boolean answered(UUID id, UUID response) {
    return database
            .sql(
                """
                update inquiry
                   set state = 'ANSWERED', response_file_id = ?, answered_at = now(), last_error = null
                 where id = ? and state <> 'ANSWERED'
                """)
            .params(response, id)
            .update()
        == 1;
  }

  @Override
  public void answeredByFile(List<UUID> ids, UUID response) {
    database
        .sql(
            """
            update inquiry
               set state = 'ANSWERED', response_file_id = ?, answered_at = now(), last_error = null
             where id = any(?)
            """)
        .params(response, ids.toArray(UUID[]::new))
        .update();
  }

  @Override
  public int unanswered(UUID id, String error, int most) {
    return database
        .sql(
            """
            update inquiry
               set attempts = attempts + 1, last_error = left(:error, 200),
                   state = case when attempts + 1 >= :most and state = 'OPEN' then 'FAILED' else state end
             where id = :id
            returning attempts
            """)
        .param("error", error)
        .param("most", most)
        .param("id", id)
        .query(Integer.class)
        .single();
  }

  private static Inquiry inquiry(ResultSet row, int number) throws SQLException {
    return new Inquiry(
        row.getObject("id", UUID.class),
        row.getObject("correlation_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("partner_id", UUID.class),
        row.getString("trace_no"),
        row.getObject("request_file_id", UUID.class),
        row.getObject("response_file_id", UUID.class),
        State.valueOf(row.getString("state")),
        row.getBoolean("is_being_asked"),
        row.getInt("attempts") > 0);
  }
}
