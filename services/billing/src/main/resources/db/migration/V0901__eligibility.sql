alter table coverage add unique (tenant_id, practice_id, id);

create table eligibility_check (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  coverage_id uuid not null,
  coverage_version integer not null,
  service_type varchar(2) not null check (service_type ~ '^[A-Z0-9]{1,2}$'),
  on_date date not null,
  state text not null default 'REQUESTED'
    check (state in ('REQUESTED', 'PENDING', 'ACTIVE', 'INACTIVE', 'NOT_FOUND', 'REJECTED', 'UNCLEAR', 'FAILED')),
  trace_no char(20) not null unique
    default upper(left(replace(gen_random_uuid()::text, '-', ''), 20)),
  copay_cents bigint check (copay_cents >= 0),
  coinsurance numeric(5, 4) check (coinsurance between 0 and 1),
  deductible_total_cents bigint check (deductible_total_cents >= 0),
  deductible_left_cents bigint check (deductible_left_cents >= 0),
  summary jsonb,
  source text not null check (source in ('PERSON', 'BATCH')),
  requested_by uuid,
  requested_at timestamptz not null,
  queued_at timestamptz,
  answered_at timestamptz,
  foreign key (tenant_id, practice_id, coverage_id) references coverage (tenant_id, practice_id, id),
  constraint eligibility_check_answered
    check ((answered_at is null) = (state in ('REQUESTED', 'PENDING')))
);

create unique index eligibility_check_open on eligibility_check (coverage_id, service_type, on_date)
  where state in ('REQUESTED', 'PENDING');
create index eligibility_check_waiting on eligibility_check (tenant_id, requested_at)
  where state in ('REQUESTED', 'PENDING');
create index eligibility_check_list on eligibility_check (coverage_id, id desc);

create table planned_visit (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  patient_id uuid not null,
  coverage_id uuid not null,
  visit_date date not null,
  source text not null check (source in ('PERSON', 'FILE')),
  created_by uuid,
  created_at timestamptz not null default now(),
  constraint planned_visit_once unique (practice_id, patient_id, visit_date),
  foreign key (tenant_id, practice_id, patient_id) references patient (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, coverage_id) references coverage (tenant_id, practice_id, id)
);

create index planned_visit_day on planned_visit (practice_id, visit_date);

select platform.enable_tenant_rls('eligibility_check', true);
select platform.enable_tenant_rls('planned_visit', true);

grant select, insert, update on eligibility_check to billing_app;
grant select, insert, delete on planned_visit to billing_app;
