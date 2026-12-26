alter table payer_rule
  add column file_answer_hours smallint not null default 24 check (file_answer_hours between 1 and 720),
  add column claim_answer_days smallint not null default 3 check (claim_answer_days between 1 and 365),
  add column decision_days smallint not null default 21 check (decision_days between 1 and 365);

alter table claim
  drop constraint claim_task_check,
  add constraint claim_task_check check (task in ('CORRECTION_FAILED', 'VOID_FAILED', 'NEW_CLAIM_FAILED',
    'ARRIVED_LATE', 'ANSWER_CONFLICT', 'TWO_LIVE_CLAIMS', 'UNKNOWN_CATEGORY', 'NO_FILE_ANSWER', 'NO_CLAIM_ANSWER',
    'NOT_FOUND_AT_PAYER', 'REMITTANCE_MISSING'));

create index claim_undecided on claim (tenant_id, state_at)
  where state in ('SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER');

create table status_inquiry (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  claim_id uuid not null,
  submission_id uuid not null,
  trace_no char(20) not null unique
    default upper(left(replace(gen_random_uuid()::text, '-', ''), 20)),
  state text not null default 'REQUESTED'
    check (state in ('REQUESTED', 'QUEUED', 'IN_PROCESS', 'FINALIZED', 'NOT_FOUND', 'UNCLEAR', 'FAILED')),
  trouble text check (trouble in ('NO_ANSWER', 'NO_PARTNER', 'NOT_WRITABLE')),
  reason text check (length(reason) between 1 and 500),
  statuses jsonb not null default '[]' check (jsonb_typeof(statuses) = 'array'),
  reported_on date,
  paid_cents bigint check (paid_cents >= 0),
  source text not null check (source in ('PERSON', 'WATCH')),
  requested_by uuid,
  requested_at timestamptz not null,
  queued_at timestamptz,
  answered_at timestamptz,
  foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, submission_id) references claim_submission (tenant_id, practice_id, id),
  constraint status_inquiry_answered check ((answered_at is null) = (state in ('REQUESTED', 'QUEUED'))),
  constraint status_inquiry_trouble check ((trouble is null) = (state <> 'FAILED')),
  constraint status_inquiry_paid check (paid_cents is null or state = 'FINALIZED')
);

create unique index status_inquiry_open on status_inquiry (claim_id) where state in ('REQUESTED', 'QUEUED');
create index status_inquiry_waiting on status_inquiry (tenant_id, requested_at)
  where state in ('REQUESTED', 'QUEUED');
create index status_inquiry_list on status_inquiry (claim_id, id desc);
create index status_inquiry_of_submission on status_inquiry (submission_id);

select platform.enable_tenant_rls('status_inquiry', true);

grant select, insert, update on status_inquiry to billing_app;
