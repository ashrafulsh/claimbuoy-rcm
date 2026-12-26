package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ClaimContent;
import io.claimbuoy.billing.application.StatusInquiryStore;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Report;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Source;
import io.claimbuoy.billing.domain.claim.StatusInquiry.State;
import io.claimbuoy.billing.domain.claim.StatusInquiry.Trouble;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcStatusInquiryStore implements StatusInquiryStore {

  static final String COLUMNS =
      """
      asked.id, asked.claim_id, asked.submission_id, asked.practice_id, asked.trace_no,
      asked.source, asked.requested_at, asked.answered_at, asked.state, asked.trouble,
      asked.reason, asked.reported_on, asked.paid_cents
      """;
  private static final String SELECT = "select " + COLUMNS + " from status_inquiry asked where ";

  private final JdbcClient database;
  private final PersonalData personal;
  private final JsonMapper json;

  JdbcStatusInquiryStore(JdbcClient database, PersonalData personal, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.json = json;
  }

  @Override
  public Optional<StatusInquiry> open(UUID claim, Instant now) {
    return database
        .sql(
            """
            insert into status_inquiry as asked
              (tenant_id, practice_id, claim_id, submission_id, source, requested_by, requested_at)
            select tenant_id, practice_id, claim_id, id, 'PERSON', cast(:actor as uuid), :now
              from (select * from claim_submission
                     where claim_id = :claim and state not in ('OMITTED', 'ABANDONED')
                     order by seq desc limit 1) sent
             where state in ('SUBMITTED', 'ACCEPTED', 'ACCEPTED_BY_PAYER')
            on conflict (claim_id) where state in ('REQUESTED', 'QUEUED') do nothing
            returning
            """
                + COLUMNS)
        .param("actor", TenantContext.require().actor())
        .param("now", Timestamp.from(now))
        .param("claim", claim)
        .query(JdbcStatusInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<StatusInquiry> alreadyOpen(UUID claim) {
    return database
        .sql(SELECT + "asked.claim_id = :claim and asked.state in ('REQUESTED', 'QUEUED')")
        .param("claim", claim)
        .query(JdbcStatusInquiryStore::inquiry)
        .optional();
  }

  @Override
  public Optional<StatusInquiry> find(UUID id) {
    return database
        .sql(SELECT + "asked.id = :id")
        .param("id", id)
        .query(JdbcStatusInquiryStore::inquiry)
        .optional();
  }

  @Override
  public List<StatusInquiry> ofClaim(UUID claim, int most) {
    return database
        .sql(SELECT + "asked.claim_id = :claim order by asked.id desc limit :most")
        .param("claim", claim)
        .param("most", most)
        .query(JdbcStatusInquiryStore::inquiry)
        .list();
  }

  @Override
  public Optional<Question> question(UUID id) {
    return database
        .sql(
            "select "
                + COLUMNS
                + """
                  , claim.payer_id, claim.pccn, sent.pcn, sent.content_enc
                    from status_inquiry asked
                    join claim on claim.id = asked.claim_id
                    join claim_submission sent on sent.id = asked.submission_id
                   where asked.id = :id
                  """)
        .param("id", id)
        .query(
            (row, number) ->
                new Question(
                    inquiry(row, number),
                    row.getObject("payer_id", UUID.class),
                    row.getString("pcn"),
                    row.getString("pccn"),
                    personal.open(
                        PersonalData.CLAIM_CONTENT,
                        row.getObject("submission_id", UUID.class),
                        row.getBytes("content_enc"),
                        ClaimContent.class)))
        .optional();
  }

  @Override
  public Optional<StatusInquiry> queue(UUID id, Instant now) {
    return database
        .sql(
            """
            update status_inquiry asked set state = 'QUEUED', queued_at = :now
             where id = :id and state = 'REQUESTED' returning
            """
                + COLUMNS)
        .param("id", id)
        .param("now", Timestamp.from(now))
        .query(JdbcStatusInquiryStore::inquiry)
        .optional();
  }

  @Override
  public List<StatusInquiry> queueSilentOnes(
      Instant askedBefore, Instant queuedBefore, Instant now, int most) {
    return database
        .sql(
            """
            update status_inquiry asked set state = 'QUEUED', queued_at = :now
             where id in (
               select id from status_inquiry
                where state = 'REQUESTED' and requested_at < :asked
                   or state = 'QUEUED' and queued_at < :queued
                order by id limit :most for update skip locked)
            returning
            """
                + COLUMNS)
        .param("asked", Timestamp.from(askedBefore))
        .param("queued", Timestamp.from(queuedBefore))
        .param("most", most)
        .param("now", Timestamp.from(now))
        .query(JdbcStatusInquiryStore::inquiry)
        .list();
  }

  @Override
  public void giveUp(Instant askedBefore, Instant now) {
    database
        .sql(
            """
            update status_inquiry set state = 'FAILED', trouble = 'NO_ANSWER', answered_at = :now
             where state = 'QUEUED' and requested_at < :before
            """)
        .param("now", Timestamp.from(now))
        .param("before", Timestamp.from(askedBefore))
        .update();
  }

  @Override
  public void answer(List<Outcome> outcomes, Instant now) {
    database
        .sql(
            """
            with said as materialized (
              select (one ->> 'id')::uuid as id, one -> 'report' as report,
                     one -> 'statuses' as statuses, one ->> 'payerClaimNumber' as payer_number,
                     (one ->> 'isKnownToPayer')::boolean as known, one ->> 'task' as task,
                     one ->> 'taskReason' as task_reason
                from jsonb_array_elements(:outcomes::jsonb) one),
            held as materialized (
              select claim.id, claim.state, claim.task from claim
               where id in (select claim_id from status_inquiry join said using (id))
               order by id for no key update),
            answered as (
              update status_inquiry asked
                 set state = said.report ->> 'state', trouble = said.report ->> 'trouble',
                     reason = said.report ->> 'reason', statuses = said.statuses,
                     reported_on = (said.report ->> 'reportedOn')::date,
                     paid_cents = (said.report ->> 'paidCents')::bigint, answered_at = :now
                from said, held
               where asked.id = said.id and held.id = asked.claim_id
                 and (asked.state in ('REQUESTED', 'QUEUED')
                      or asked.state = 'FAILED' and said.report ->> 'state' <> 'FAILED')
              returning asked.id, asked.tenant_id, asked.practice_id, asked.claim_id,
                        asked.submission_id, asked.reason, asked.state, held.state as claim_state,
                        held.task as task_before, said.payer_number, said.known, said.task,
                        said.task_reason),
            latest as (
              select distinct on (claim_id) *,
                     claim_state in ('SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER')
                       and not exists (select from claim_submission sent
                                         join claim_submission later
                                           on later.claim_id = sent.claim_id and later.seq > sent.seq
                                          and later.state not in ('OMITTED', 'ABANDONED')
                                        where sent.id = submission_id) as counts
                from answered where state <> 'FAILED' order by claim_id, id desc),
            told as (
              update claim
                 set pccn = coalesce(claim.pccn, latest.payer_number), version = claim.version + 1,
                     task = case when tasks.changes then latest.task else claim.task end,
                     task_reason = case when tasks.changes then latest.task_reason
                                        else claim.task_reason end
                from latest
                cross join lateral (
                  select latest.counts and (latest.task is not null or latest.known)
                         and (latest.task_before is null or latest.task_before = any(:silences))
                         and latest.task_before is distinct from latest.task as changes) tasks
               where claim.id = latest.claim_id and claim.state <> 'VOIDED'
                 and (tasks.changes or claim.pccn is null and latest.payer_number is not null))
            insert into claim_event
              (tenant_id, practice_id, claim_id, submission_id, kind, from_state, to_state, at,
               detail)
            select tenant_id, practice_id, claim_id, submission_id, 'STATUS_REPORTED', claim_state,
                   claim_state, :now, jsonb_build_object('reason', reason)
              from answered where state <> 'FAILED' order by id
            """)
        .param("outcomes", json.writeValueAsString(outcomes))
        .param("silences", JdbcClaimAnswerStore.SILENCES)
        .param("now", Timestamp.from(now))
        .update();
  }

  static StatusInquiry inquiry(ResultSet row, int number) throws SQLException {
    String trouble = row.getString("trouble");
    Timestamp answered = row.getTimestamp("answered_at");
    return new StatusInquiry(
        row.getObject("id", UUID.class),
        row.getObject("claim_id", UUID.class),
        row.getObject("submission_id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getString("trace_no"),
        Source.valueOf(row.getString("source")),
        row.getTimestamp("requested_at").toInstant(),
        answered == null ? null : answered.toInstant(),
        new Report(
            State.valueOf(row.getString("state")),
            trouble == null ? null : Trouble.valueOf(trouble),
            row.getString("reason"),
            row.getObject("reported_on", LocalDate.class),
            row.getObject("paid_cents", Long.class)));
  }
}
