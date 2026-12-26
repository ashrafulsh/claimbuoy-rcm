alter table code_entry add column attributes jsonb check (jsonb_typeof(attributes) = 'object');

alter table claim
  add column reject_stage text check (reject_stage in ('ENVELOPE', 'SYNTAX', 'FRONT_DOOR', 'FILE')),
  add column reject_codes jsonb check (jsonb_typeof(reject_codes) = 'array'),
  add column reject_reason text check (length(reject_reason) between 1 and 500),
  add constraint claim_reject check (num_nulls(reject_stage, reject_codes, reject_reason) in (0, 3)),
  drop constraint claim_task_check,
  add constraint claim_task_check check (task in ('CORRECTION_FAILED', 'VOID_FAILED', 'NEW_CLAIM_FAILED',
    'ARRIVED_LATE', 'ANSWER_CONFLICT', 'TWO_LIVE_CLAIMS', 'UNKNOWN_CATEGORY'));

create index claim_rejected on claim (practice_id, service_date, id)
  where reject_stage is not null and state <> 'VOIDED';

alter table claim_batch add column syntax_accepted_at timestamptz;

alter table claim_submission
  drop constraint claim_submission_state_check,
  add constraint claim_submission_state_check check (state in (
    'QUEUED', 'SUBMITTED', 'OMITTED', 'ABANDONED', 'ACCEPTED', 'REJECTED', 'ACCEPTED_BY_PAYER'));

drop index claim_submission_of_coverage;
create index claim_submission_of_coverage on claim_submission (coverage_id)
  where state in ('QUEUED', 'SUBMITTED', 'ACCEPTED', 'ACCEPTED_BY_PAYER');

create or replace function submission_only_answers() returns trigger language plpgsql as $$
declare
  ranks constant text[] := array['SUBMITTED', 'ACCEPTED', 'REJECTED', 'ACCEPTED_BY_PAYER'];
begin
  if (to_jsonb(new) - 'state') is distinct from (to_jsonb(old) - 'state')
      or not (old.state = 'QUEUED' and new.state in ('SUBMITTED', 'OMITTED', 'ABANDONED')
              or coalesce(array_position(ranks, new.state) > array_position(ranks, old.state), false)) then
    raise exception 'a submission never changes' using errcode = 'restrict_violation';
  end if;
  return new;
end
$$;
