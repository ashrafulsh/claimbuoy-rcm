package io.claimbuoy.ledger.adapter.out.jdbc;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.claimbuoy.ledger.application.ApprovalStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcApprovalStore implements ApprovalStore {

  private static final JsonMapper JSON =
      JsonMapper.builder()
          .changeDefaultPropertyInclusion(
              all -> all.withValueInclusion(JsonInclude.Include.NON_NULL))
          .build();
  private static final String ROW =
      """
      select request.*, payment.trace_no, payment.payment_date, payer.name as payer_name
        from approval_request request
        left join remit_posting payment
          on payment.remittance_id = (request.detail ->> 'remittance')::uuid
        left join payer_ref payer on payer.payer_id = payment.payer_id
      """;

  private final JdbcClient database;

  JdbcApprovalStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Optional<UUID> add(NewRequest request) {
    return database
        .sql(
            """
            insert into approval_request
              (tenant_id, practice_id, kind, subject_type, subject_id, amount_cents, detail, reason,
               requested_by)
            values (:tenant, :practice, :kind, :type, :subject, :cents, :detail::jsonb, :reason,
                    :actor)
            on conflict (kind, subject_id) where state = 'OPEN' do nothing
            returning id
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("practice", request.practice())
        .param("kind", request.kind().name())
        .param("type", request.kind().subject())
        .param("subject", request.subject())
        .param("cents", request.cents())
        .param("detail", JSON.writeValueAsString(request.detail()))
        .param("reason", request.reason())
        .param("actor", TenantContext.require().actor())
        .query(UUID.class)
        .optional();
  }

  @Override
  public Optional<Request> find(UUID id) {
    return one(id, "");
  }

  @Override
  public Optional<Request> hold(UUID id) {
    return one(id, " for update of request");
  }

  @Override
  public Optional<Request> waiting(UUID subject) {
    return database
        .sql(ROW + " where request.subject_id = :subject and request.state = 'OPEN' limit 1")
        .param("subject", subject)
        .query((row, number) -> request(row))
        .optional();
  }

  private Optional<Request> one(UUID id, String lock) {
    return database
        .sql(ROW + " where request.id = :id" + lock)
        .param("id", id)
        .query((row, number) -> request(row))
        .optional();
  }

  @Override
  public List<Request> page(UUID practice, State state, UUID after, int most) {
    return database
        .sql(
            ROW
                + """
                 where request.practice_id = :practice and request.state = :state
                   and (cast(:after as uuid) is null or request.id > :after)
                 order by request.id
                 limit :most
                """)
        .param("practice", practice)
        .param("state", state.name())
        .param("after", after)
        .param("most", most)
        .query((row, number) -> request(row))
        .list();
  }

  @Override
  public void decide(UUID id, State state, String note) {
    database
        .sql(
            """
            update approval_request
               set state = :state, decided_by = :actor, decided_at = now(), decision_note = :note
             where id = :id and state = 'OPEN'
            """)
        .param("state", state.name())
        .param("actor", TenantContext.require().actor())
        .param("note", note)
        .param("id", id)
        .update();
  }

  private static Request request(ResultSet row) throws SQLException {
    return new Request(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        Kind.valueOf(row.getString("kind")),
        row.getObject("subject_id", UUID.class),
        row.getLong("amount_cents"),
        row.getString("reason"),
        State.valueOf(row.getString("state")),
        row.getObject("requested_by", UUID.class),
        instant(row, "requested_at"),
        instant(row, "decided_at"),
        row.getString("decision_note"),
        JSON.readValue(row.getString("detail"), Detail.class),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getString("payer_name"));
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    OffsetDateTime at = row.getObject(column, OffsetDateTime.class);
    return at == null ? null : at.toInstant();
  }
}
