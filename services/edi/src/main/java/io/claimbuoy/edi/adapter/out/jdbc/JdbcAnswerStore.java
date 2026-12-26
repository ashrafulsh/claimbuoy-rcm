package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.AnswerStore;
import io.claimbuoy.edi.domain.Reading.ClaimAnswer;
import io.claimbuoy.edi.domain.Reading.ClaimStatus;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcAnswerStore implements AnswerStore {

  private record Row(
      String pcn, String pccn, String category, String status, List<String> issues) {}

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcAnswerStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public List<BatchAnswer> aboutBatches(UUID file) {
    return database
        .sql(
            """
            select batch.id, batch.practice_id, answer.kind, answer.code, answer.issues::text,
                   batch.last_put_started_at
              from ack_result answer
              left join transaction_set sent on sent.id = answer.about_transaction_id
              join interchange envelope
                on envelope.id = coalesce(answer.about_interchange_id, sent.interchange_id)
              join outbound_batch batch on batch.raw_file_id = envelope.raw_file_id
             where answer.raw_file_id = :file and answer.kind in ('TA1', '999')
             order by answer.id
            """)
        .param("file", file)
        .query(
            (row, number) ->
                new BatchAnswer(
                    row.getObject("id", UUID.class),
                    row.getObject("practice_id", UUID.class),
                    row.getString("kind"),
                    row.getString("code"),
                    List.of(json.readValue(row.getString("issues"), String[].class)),
                    time(row.getTimestamp("last_put_started_at"))))
        .list();
  }

  @Override
  public List<Matched> keep(UUID file, List<ClaimAnswer> claims) {
    return database
        .sql(
            """
            with given as (
              select pcn, pccn, category, status, issues
                from jsonb_to_recordset(cast(:rows as jsonb))
                  as given (pcn text, pccn text, category text, status text, issues jsonb)),
            known as (
              select given.*, sent.submission_id, sent.claim_id, sent.practice_id, sent.position,
                     sent.outbound_batch_id, sent.last_put_started_at
                from given
                left join lateral (
                  select one.*, batch.last_put_started_at
                    from outbound_claim one
                    join outbound_batch batch on batch.id = one.outbound_batch_id
                   where one.tenant_id = :tenant and one.pcn = given.pcn
                     and batch.partner_id = (select partner_id from raw_file where id = :file)
                   order by one.outbound_batch_id desc limit 1) sent on true),
            kept as (
              insert into ack_result
                (tenant_id, raw_file_id, kind, pcn, pccn, category, status, issues, match_state,
                 outbound_batch_id, submission_id, claim_position)
              select :tenant, :file, '277CA', pcn, pccn, category, status, issues,
                     case when submission_id is null then 'UNMATCHED' else 'MATCHED' end,
                     outbound_batch_id, submission_id, position
                from known)
            select pcn, claim_id, submission_id, outbound_batch_id, practice_id, last_put_started_at
              from known where submission_id is not null
            """)
        .param("tenant", TenantContext.require().tenant())
        .param("file", file)
        .param("rows", json.writeValueAsString(claims.stream().map(JdbcAnswerStore::row).toList()))
        .query(
            (row, number) ->
                new Matched(
                    row.getString("pcn"),
                    row.getObject("claim_id", UUID.class),
                    row.getObject("submission_id", UUID.class),
                    row.getObject("outbound_batch_id", UUID.class),
                    row.getObject("practice_id", UUID.class),
                    time(row.getTimestamp("last_put_started_at"))))
        .list();
  }

  private static Row row(ClaimAnswer claim) {
    ClaimStatus first =
        claim.statuses().isEmpty()
            ? new ClaimStatus(null, null, null)
            : claim.statuses().getFirst();
    return new Row(
        claim.pcn(),
        claim.payerClaimNumber(),
        first.category(),
        first.status(),
        claim.statuses().stream().skip(1).map(JdbcAnswerStore::shown).toList());
  }

  private static String shown(ClaimStatus status) {
    return Stream.of(status.category(), status.status(), status.entity())
        .filter(part -> !part.isEmpty())
        .collect(Collectors.joining(":"));
  }

  private static Instant time(Timestamp stored) {
    return stored == null ? null : stored.toInstant();
  }
}
