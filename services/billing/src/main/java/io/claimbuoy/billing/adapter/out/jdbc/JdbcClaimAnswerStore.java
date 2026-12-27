package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ClaimAnswerStore;
import io.claimbuoy.billing.domain.claim.ClaimState;
import io.claimbuoy.billing.domain.claim.Standing;
import io.claimbuoy.billing.domain.claim.SubmissionState;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcClaimAnswerStore implements ClaimAnswerStore {

  static final String[] SILENCES = {"NO_FILE_ANSWER", "NO_CLAIM_ANSWER", "NOT_FOUND_AT_PAYER"};

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcClaimAnswerStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public List<UUID> submissions(UUID batch) {
    return database
        .sql(
            """
            select id from claim_submission
             where batch_id = :batch and state not in ('OMITTED', 'ABANDONED') order by id
            """)
        .param("batch", batch)
        .query(UUID.class)
        .list();
  }

  @Override
  public void hold(Collection<UUID> submissions) {
    database
        .sql(
            """
            with batches as materialized (
              select id from claim_batch
               where id in (select batch_id from claim_submission where id = any(:ids))
               order by id for no key update)
            select id from claim
             where (select count(*) from batches) > 0
               and id in (select claim_id from claim_submission where id = any(:ids))
             order by id for no key update
            """)
        .param("ids", submissions.toArray(UUID[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Held> held(Collection<UUID> submissions, Instant now) {
    return database
        .sql(
            """
            select sent.id, sent.claim_id, sent.practice_id, sent.batch_id, sent.seq, sent.pcn,
                   sent.frequency, sent.from_state, sent.state as sent_state, payer.kind,
                   claim.state, claim.reject_stage is not null as rejected, claim.encounter_id,
                   claim.payer_id, claim.pccn,
                   (sent.created_at at time zone practice.time_zone)::date as sent_on,
                   (cast(:now as timestamptz) at time zone practice.time_zone)::date as today,
                   not exists (select from claim_submission later
                                where later.claim_id = sent.claim_id and later.seq > sent.seq
                                  and later.state not in ('OMITTED', 'ABANDONED')) as last,
                   exists (select from claim_submission later
                            where later.claim_id = sent.claim_id and later.seq > sent.seq
                              and later.state not in ('OMITTED', 'ABANDONED', 'REJECTED')) as later_out
              from claim_submission sent
              join claim on claim.id = sent.claim_id
              join payer on payer.id = claim.payer_id
              join practice on practice.id = claim.practice_id
             where sent.id = any(:ids) order by sent.claim_id
            """)
        .param("ids", submissions.toArray(UUID[]::new))
        .param("now", Timestamp.from(now))
        .query(
            (row, number) ->
                new Held(
                    JdbcClaimStore.sent(row),
                    new Standing(
                        SubmissionState.valueOf(row.getString("sent_state")),
                        ClaimState.valueOf(row.getString("state")),
                        ClaimState.valueOf(row.getString("from_state")),
                        row.getBoolean("rejected"),
                        row.getBoolean("last"),
                        row.getBoolean("later_out")),
                    row.getObject("encounter_id", UUID.class),
                    row.getObject("payer_id", UUID.class),
                    row.getString("pccn"),
                    row.getObject("sent_on", LocalDate.class),
                    row.getObject("today", LocalDate.class)))
        .list();
  }

  @Override
  public void arrived(Collection<UUID> submissions) {
    database
        .sql(
            """
            update claim_submission set state = 'SUBMITTED'
             where id = any(:ids) and state = 'QUEUED'
            """)
        .param("ids", submissions.toArray(UUID[]::new))
        .update();
  }

  @Override
  public void apply(List<Outcome> outcomes, Instant now) {
    database
        .sql(
            """
            with wanted as materialized (
              select (one ->> 'submission')::uuid as submission, (one ->> 'claim')::uuid as claim,
                     one ->> 'answered' as answered, one ->> 'to' as to_state, one ->> 'kind' as kind,
                     one -> 'detail' as detail, one ->> 'task' as task,
                     one ->> 'taskReason' as task_reason, one -> 'reject' as reject,
                     (one ->> 'isRejectOver')::boolean as reject_over,
                     one ->> 'payerNumber' as payer_number, one ->> 'met' as met,
                     (one ->> 'metOn')::date as met_on
                from jsonb_array_elements(:outcomes::jsonb) one),
            known as materialized (
              select claim.id, claim.tenant_id, claim.practice_id, claim.state, wanted.*,
                     claim.task = any(:silences)
                       and not exists (select from claim_submission sent
                                         join claim_submission later
                                           on later.claim_id = sent.claim_id and later.seq > sent.seq
                                          and later.state not in ('OMITTED', 'ABANDONED')
                                        where sent.id = wanted.submission) as breaks_silence
                from wanted join claim on claim.id = wanted.claim),
            answered as (
              update claim_submission sent set state = known.answered
                from known where sent.id = known.submission and sent.state <> known.answered),
            moved as (
              update claim
                 set state = known.to_state, version = version + 1,
                     state_at = case when claim.state = known.to_state then claim.state_at
                                     else :now end,
                     pccn = coalesce(known.payer_number, claim.pccn),
                     task = case when claim.task = 'TWO_LIVE_CLAIMS' then claim.task
                                 when known.breaks_silence then known.task
                                 else coalesce(known.task, claim.task) end,
                     task_reason = case when claim.task = 'TWO_LIVE_CLAIMS' then claim.task_reason
                                        when known.breaks_silence then known.task_reason
                                        else coalesce(known.task_reason, claim.task_reason) end,
                     reject_stage = case when known.reject_over then null
                                         when known.reject ->> 'stage' is null then claim.reject_stage
                                         else known.reject ->> 'stage' end,
                     reject_codes = case when known.reject_over then null
                                         when known.reject ->> 'stage' is null then claim.reject_codes
                                         else known.reject -> 'codes' end,
                     reject_reason = case when known.reject_over then null
                                          when known.reject ->> 'stage' is null then claim.reject_reason
                                          else known.reject ->> 'reason' end
                from known
               where claim.id = known.claim and claim.state <> 'VOIDED'
                 and (claim.state <> known.to_state or known.task is not null or known.reject_over
                      or known.breaks_silence
                      or known.reject ->> 'stage' is not null or known.payer_number is not null)),
            met as (
              update deadline due set state = 'MET', met_on = known.met_on
                from known
               where due.claim_id = known.claim and due.kind = known.met
                 and due.state in ('OPEN', 'MISSED'))
            insert into claim_event
              (tenant_id, practice_id, claim_id, submission_id, kind, from_state, to_state, at,
               detail)
            select tenant_id, practice_id, claim, submission, kind, state, to_state, :now, detail
              from known order by claim
            """)
        .param("outcomes", json.writeValueAsString(outcomes))
        .param("silences", SILENCES)
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public void readable(UUID batch, Instant at) {
    database
        .sql(
            """
            with read as (
              update claim_batch set syntax_accepted_at = :at
               where id = :batch and syntax_accepted_at is null returning id)
            update claim set task = null, task_reason = null, version = version + 1
             where task = 'NO_FILE_ANSWER'
               and id in (select sent.claim_id from read
                            join claim_submission sent on sent.batch_id = read.id
                           where not exists (
                             select from claim_submission later
                              where later.claim_id = sent.claim_id and later.seq > sent.seq
                                and later.state not in ('OMITTED', 'ABANDONED')))
            """)
        .param("batch", batch)
        .param("at", Timestamp.from(at))
        .update();
  }

  @Override
  public int batchesPassing(Map<UUID, Integer> justRejected, int smallest, int oneIn) {
    List<UUID> batches = List.copyOf(justRejected.keySet());
    return database
        .sql(
            """
            select count(*)
              from (select batch.claims, fresh.rejected as fresh,
                           (select count(*) from claim_submission sent
                             where sent.batch_id = batch.id and sent.state = 'REJECTED') as rejected
                      from unnest(:batches::uuid[], :counts::integer[]) as fresh (batch, rejected)
                      join claim_batch batch on batch.id = fresh.batch) share
             where claims >= :smallest and rejected * :oneIn > claims
               and (rejected - fresh) * :oneIn <= claims
            """)
        .param("batches", batches.toArray(UUID[]::new))
        .param("counts", batches.stream().map(justRejected::get).toArray(Integer[]::new))
        .param("smallest", smallest)
        .param("oneIn", oneIn)
        .query(Integer.class)
        .single();
  }
}
