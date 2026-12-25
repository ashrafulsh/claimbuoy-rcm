package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.InquiryStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcInquiryStore implements InquiryStore {

  private static final String SELECT =
      """
      select id, correlation_id, practice_id, partner_id, request_file_id, response_file_id, state,
             coalesce(asked_until > now(), false) as is_being_asked
        from inquiry where kind = 'ELIGIBILITY' and\s\
      """;

  private final JdbcClient database;

  JdbcInquiryStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Optional<Inquiry> byTrace(String trace) {
    return database
        .sql(SELECT + "trace_no = ?")
        .param(trace)
        .query(JdbcInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<Inquiry> byCheck(UUID check) {
    return database
        .sql(SELECT + "correlation_id = ?")
        .param(check)
        .query(JdbcInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<UUID> open(UUID partner, UUID practice, String trace, UUID check) {
    return database
        .sql(
            """
            insert into inquiry (tenant_id, practice_id, partner_id, kind, trace_no, correlation_id)
            values (:tenant, :practice, :partner, 'ELIGIBILITY', :trace, :check)
            on conflict (tenant_id, trace_no) do nothing returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", practice)
        .param("partner", partner)
        .param("trace", trace)
        .param("check", check)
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
        row.getObject("request_file_id", UUID.class),
        row.getObject("response_file_id", UUID.class),
        State.valueOf(row.getString("state")),
        row.getBoolean("is_being_asked"));
  }
}
