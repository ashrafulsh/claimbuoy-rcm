alter table practice
  add column address jsonb check (jsonb_typeof(address) = 'object');

alter table coverage add unique (tenant_id, practice_id, id, payer_id);

create table claim (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  encounter_id uuid not null,
  coverage_id uuid not null,
  payer_id uuid not null,
  order_no smallint not null check (order_no between 1 and 3),
  service_date date not null,
  state text not null default 'DRAFT' check (state in (
    'DRAFT', 'SCRUB_FAILED', 'READY', 'QUEUED', 'SUBMITTED', 'ACCEPTED_BY_CLEARINGHOUSE', 'ACCEPTED_BY_PAYER',
    'REJECTED', 'ADJUDICATED_PAID', 'ADJUDICATED_PARTIAL', 'ADJUDICATED_DENIED', 'CLOSED', 'VOIDED')),
  state_at timestamptz not null default now(),
  clean_first_pass boolean,
  charge_cents bigint not null check (charge_cents >= 0),
  expected_cents bigint check (expected_cents >= 0),
  pccn varchar(50) check (pccn <> ''),
  adjudicated_on date,
  assigned_to uuid,
  task text check (task in ('CORRECTION_FAILED', 'VOID_FAILED', 'NEW_CLAIM_FAILED')),
  task_reason text check (length(task_reason) between 1 and 200),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  unique (encounter_id, order_no),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, encounter_id) references encounter (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, coverage_id, payer_id) references coverage (tenant_id, practice_id, id, payer_id),
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  foreign key (tenant_id, assigned_to) references app_user (tenant_id, id),
  constraint claim_task check ((task is null) = (task_reason is null))
);

create index claim_by_day on claim (practice_id, service_date, id);
create index claim_by_state on claim (practice_id, state, service_date, id);
create index claim_with_task on claim (practice_id, service_date, id) where task is not null;
create index claim_of_coverage on claim (coverage_id);

create table claim_line (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  claim_id uuid not null,
  charge_line_id uuid not null,
  line_no smallint not null check (line_no between 1 and 50),
  charge_cents bigint not null check (charge_cents >= 0),
  expected_cents bigint check (expected_cents >= 0),
  no_price text check (no_price in ('NO_CONTRACT', 'NO_TERM', 'NO_FEE')),
  price_steps jsonb not null check (jsonb_typeof(price_steps) = 'array'),
  unique (claim_id, line_no),
  unique (claim_id, charge_line_id),
  foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, charge_line_id) references charge_line (tenant_id, practice_id, id),
  constraint claim_line_price check ((expected_cents is null) = (no_price is not null))
);

create index claim_line_of_charge on claim_line (charge_line_id);

create table claim_batch (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  state text not null default 'QUEUED'
    check (state in ('QUEUED', 'UNKNOWN', 'HELD', 'REFUSED', 'SENT', 'ABANDONED')),
  state_code varchar(60) check (state_code <> ''),
  state_at timestamptz not null default now(),
  claims integer not null check (claims between 1 and 5000),
  sent_at timestamptz,
  created_by uuid,
  created_at timestamptz not null default now(),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id),
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  constraint claim_batch_sent check ((state = 'SENT') = (sent_at is not null))
);

create index claim_batch_list on claim_batch (practice_id, id desc);

create table claim_submission (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  claim_id uuid not null,
  seq smallint not null check (seq >= 1),
  pcn varchar(20) collate "C" not null check (pcn ~ '^[0-9A-HJKMNP-TV-Z]{17}$'),
  frequency char(1) not null check (frequency in ('1', '7', '8')),
  payer_claim_number varchar(50),
  coverage_id uuid not null,
  content_enc bytea not null,
  content_hash bytea not null check (length(content_hash) = 32),
  batch_id uuid not null,
  from_state text not null,
  state text not null default 'QUEUED'
    check (state in ('QUEUED', 'SUBMITTED', 'OMITTED', 'ABANDONED', 'ACCEPTED', 'REJECTED')),
  created_by uuid,
  created_at timestamptz not null default now(),
  unique (tenant_id, pcn),
  unique (claim_id, seq),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, coverage_id) references coverage (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, batch_id) references claim_batch (tenant_id, practice_id, id),
  constraint claim_submission_number check ((frequency = '1') = (payer_claim_number is null))
);

create index claim_submission_of_batch on claim_submission (batch_id, state);
create unique index claim_submission_one_at_a_time on claim_submission (claim_id) where state = 'QUEUED';
create index claim_submission_of_coverage on claim_submission (coverage_id) where state in ('QUEUED', 'SUBMITTED', 'ACCEPTED');

create table claim_event (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  claim_id uuid not null,
  submission_id uuid,
  kind text not null check (length(kind) between 1 and 40),
  from_state text,
  to_state text,
  by uuid,
  at timestamptz not null,
  detail jsonb not null default '{}' check (jsonb_typeof(detail) = 'object'),
  foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, submission_id) references claim_submission (tenant_id, practice_id, id)
);

create index claim_event_of_claim on claim_event (claim_id, id);

create table deadline (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  kind text not null check (kind in ('FILING_ORIGINAL', 'FILING_CORRECTED')),
  claim_id uuid not null,
  due_on date not null,
  basis jsonb not null check (jsonb_typeof(basis) = 'object'),
  state text not null default 'OPEN' check (state in ('OPEN', 'MET', 'MISSED', 'CANCELLED')),
  met_on date,
  met_by_posting uuid,
  acknowledged_by uuid,
  acknowledged_at timestamptz,
  acknowledge_note text check (length(acknowledge_note) between 1 and 200),
  unique (claim_id, kind),
  foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id),
  constraint deadline_met check ((state = 'MET') = (met_on is not null))
);

create index deadline_list on deadline (practice_id, state, due_on, id);
create index deadline_worklist on deadline (practice_id, due_on, id) where state in ('OPEN', 'MISSED');

alter table scrub_run add foreign key (tenant_id, practice_id, claim_id) references claim (tenant_id, practice_id, id);

alter table scrub_finding
  alter column rule_id drop not null,
  add constraint scrub_finding_of_a_rule check ((rule_id is null) = (code like 'EDI-%') and (rule_id is not null or state = 'OPEN'));

create function claim_keeps_its_visit() returns trigger language plpgsql as $$
begin
  if old.state = 'VOIDED'
      or (new.tenant_id, new.practice_id, new.encounter_id, new.coverage_id, new.payer_id, new.order_no,
          new.service_date, new.charge_cents)
         is distinct from
         (old.tenant_id, old.practice_id, old.encounter_id, old.coverage_id, old.payer_id, old.order_no,
          old.service_date, old.charge_cents) then
    raise exception 'the claim keeps its visit' using errcode = 'restrict_violation';
  end if;
  return new;
end
$$;

create function submission_only_answers() returns trigger language plpgsql as $$
begin
  if (to_jsonb(new) - 'state') is distinct from (to_jsonb(old) - 'state')
      or not (old.state = 'QUEUED' and new.state in ('SUBMITTED', 'OMITTED', 'ABANDONED')
              or old.state = 'SUBMITTED' and new.state in ('ACCEPTED', 'REJECTED')) then
    raise exception 'a submission never changes' using errcode = 'restrict_violation';
  end if;
  return new;
end
$$;

create trigger claim_of_one_visit before update on claim
  for each row execute function claim_keeps_its_visit();
create trigger claim_submission_stays before update on claim_submission
  for each row execute function submission_only_answers();

select platform.enable_tenant_rls('claim', true);
select platform.enable_tenant_rls('claim_line', true);
select platform.enable_tenant_rls('claim_batch', true);
select platform.enable_tenant_rls('claim_submission', true);
select platform.enable_tenant_rls('claim_event', true);
select platform.enable_tenant_rls('deadline', true);

grant select, insert, update on claim, claim_batch, deadline to billing_app;
grant select, insert on claim_line, claim_event to billing_app;
grant select, insert, update (state) on claim_submission to billing_app;
