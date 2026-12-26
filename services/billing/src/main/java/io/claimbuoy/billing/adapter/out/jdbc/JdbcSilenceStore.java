package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.SilenceStore;
import io.claimbuoy.billing.domain.claim.StatusInquiry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcSilenceStore implements SilenceStore {

  private static final String UNDECIDED =
      """
      with undecided as materialized (
        select claim.id, claim.tenant_id, claim.practice_id, claim.state, claim.state_at,
               sent.id as submission, sent.state as sent_state, batch.sent_at,
               batch.syntax_accepted_at, asked.is_known, asked.finalized_at,
               practice.time_zone, (cast(:now as timestamptz) at time zone practice.time_zone)::date as today,
               coalesce(rule.file_answer_hours, 24) as file_answer_hours,
               coalesce(rule.claim_answer_days, 3) as claim_answer_days,
               coalesce(rule.decision_days, 21) as decision_days
          from claim
          join practice on practice.id = claim.practice_id
          join lateral (
            select * from claim_submission where claim_id = claim.id
               and state not in ('OMITTED', 'ABANDONED') order by seq desc limit 1) sent on true
          join claim_batch batch on batch.id = sent.batch_id
          left join payer_rule rule
            on rule.payer_id = claim.payer_id and rule.effective @> claim.service_date
          cross join lateral (
            select coalesce(bool_or(state in ('IN_PROCESS', 'FINALIZED')), false) as is_known,
                   min(answered_at) filter (where state = 'FINALIZED') as finalized_at
              from status_inquiry where submission_id = sent.id) asked
         where claim.state in ('SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER')
           and claim.state_at < cast(:now as timestamptz) - interval '1 hour')
      """;

  private final JdbcClient database;

  JdbcSilenceStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public void raise(Instant now) {
    database
        .sql(
            UNDECIDED
                + """
                  , wanted as (
                    select *, case
                      when today - (finalized_at at time zone time_zone)::date > 10
                        then 'REMITTANCE_MISSING'
                      when sent_state <> 'SUBMITTED' or is_known then null
                      when today - (sent_at at time zone time_zone)::date > claim_answer_days
                        then 'NO_CLAIM_ANSWER'
                      when syntax_accepted_at is null
                           and sent_at < cast(:now as timestamptz) - make_interval(hours => file_answer_hours)
                        then 'NO_FILE_ANSWER' end as task
                      from undecided),
                  due as materialized (
                    select claim.id, wanted.submission, wanted.task, words.reason
                      from wanted join claim on claim.id = wanted.id
                      join (values
                        ('NO_FILE_ANSWER', 'The clearinghouse did not say whether it could read the file. Ask it before the filing limit.'),
                        ('NO_CLAIM_ANSWER', 'The file was sent, and no answer about this claim came. Ask the payer or the clearinghouse.'),
                        ('REMITTANCE_MISSING', 'The payer decided this claim days ago, and no remittance came. Ask the payer for it.'))
                        as words (task, reason) on words.task = wanted.task
                     where claim.state = wanted.state
                       and (claim.task is null or claim.task in ('NO_FILE_ANSWER', 'NO_CLAIM_ANSWER'))
                       and not exists (
                         select from claim_event raised
                          where raised.claim_id = wanted.id and raised.submission_id = wanted.submission
                            and raised.kind = wanted.task)
                     order by claim.id for no key update of claim),
                  raised as (
                    update claim set task = due.task, task_reason = due.reason, version = version + 1
                      from due where claim.id = due.id
                    returning claim.id, claim.tenant_id, claim.practice_id, claim.state,
                              due.submission, due.task, due.reason)
                  insert into claim_event
                    (tenant_id, practice_id, claim_id, submission_id, kind, from_state, to_state, at,
                     detail)
                  select tenant_id, practice_id, id, submission, task, state, state, cast(:now as timestamptz),
                         jsonb_build_object('reason', reason)
                    from raised order by id
                  """)
        .param("now", Timestamp.from(now))
        .update();
  }

  @Override
  public List<StatusInquiry> askAboutUndecided(Instant now, int most) {
    return database
        .sql(
            UNDECIDED
                + """
                  insert into status_inquiry as asked
                    (tenant_id, practice_id, claim_id, submission_id, state, source, requested_at,
                     queued_at)
                  select tenant_id, practice_id, id, submission, 'QUEUED', 'WATCH', cast(:now as timestamptz), cast(:now as timestamptz)
                    from undecided
                   where (sent_state in ('ACCEPTED', 'ACCEPTED_BY_PAYER') or is_known)
                     and today - (state_at at time zone time_zone)::date > decision_days
                     and not exists (
                       select from status_inquiry earlier
                        where earlier.submission_id = undecided.submission
                          and earlier.requested_at
                              > cast(:now as timestamptz) - make_interval(days => case earlier.state when 'FAILED' then 7
                                                                  else decision_days end))
                   order by state_at limit :most
                  on conflict (claim_id) where state in ('REQUESTED', 'QUEUED') do nothing
                  returning
                  """
                + JdbcStatusInquiryStore.COLUMNS)
        .param("now", Timestamp.from(now))
        .param("most", most)
        .query(JdbcStatusInquiryStore::inquiry)
        .list();
  }

  @Override
  public int silent() {
    return database
        .sql(
            """
            select count(*) from claim
             where task in ('NO_FILE_ANSWER', 'NO_CLAIM_ANSWER', 'REMITTANCE_MISSING')
            """)
        .query(Integer.class)
        .single();
  }
}
