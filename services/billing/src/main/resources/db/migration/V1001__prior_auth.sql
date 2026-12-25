alter table payer_rule
  add column auth_required_masks text[] not null default '{}' check (cardinality(auth_required_masks) <= 50),
  add column auth_urgent_hours integer check (auth_urgent_hours between 1 and 720),
  add column auth_standard_days integer check (auth_standard_days between 1 and 365);

alter table provider add unique (tenant_id, practice_id, id);

create table prior_auth (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  patient_id uuid not null,
  coverage_id uuid not null,
  provider_id uuid not null,
  urgency text not null check (urgency in ('URGENT', 'STANDARD')),
  route text not null check (route in ('X12_278', 'FHIR', 'MANUAL')),
  state text not null default 'DRAFT'
    check (state in ('DRAFT', 'SENT', 'PENDED', 'APPROVED', 'PARTIAL', 'DENIED', 'FAILED', 'EXPIRED', 'USED_UP', 'CANCELLED')),
  auth_number varchar(50) check (auth_number <> ''),
  trace_no char(20) not null unique
    default upper(left(replace(gen_random_uuid()::text, '-', ''), 20)),
  round integer not null default 0 check (round >= 0),
  asked_at timestamptz,
  sent_at timestamptz,
  due_at timestamptz,
  decided_at timestamptz,
  reason_code varchar(100),
  trouble text check (trouble in ('NO_ANSWER', 'NO_PARTNER', 'NOT_WRITABLE', 'REFUSED', 'UNCLEAR', 'NO_NUMBER', 'TWO_NUMBERS')),
  has_texts boolean not null default false,
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, patient_id) references patient (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, coverage_id) references coverage (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, provider_id) references provider (tenant_id, practice_id, id),
  constraint prior_auth_sent check ((state = 'DRAFT') = (sent_at is null)),
  constraint prior_auth_has_a_number
    check (auth_number is not null or state in ('DRAFT', 'SENT', 'PENDED', 'DENIED', 'FAILED')),
  constraint prior_auth_trouble check ((state = 'FAILED') = (trouble is not null))
);

create index prior_auth_open on prior_auth (tenant_id, asked_at) where state in ('SENT', 'PENDED');
create index prior_auth_list on prior_auth (tenant_id, practice_id, state);
create index prior_auth_of_coverage on prior_auth (coverage_id, id desc);
create index prior_auth_of_patient on prior_auth (patient_id, id desc);

create table prior_auth_line (
  id uuid primary key default uuidv7(),
  prior_auth_id uuid not null,
  tenant_id uuid not null,
  practice_id uuid not null,
  code varchar(20) not null,
  requested_units integer not null check (requested_units between 1 and 999),
  wanted daterange not null check (not isempty(wanted) and not lower_inf(wanted) and not upper_inf(wanted)),
  approved_units integer check (approved_units between 0 and 99999),
  used_units integer not null default 0 check (used_units >= 0),
  valid daterange check (not isempty(valid) and not lower_inf(valid)),
  unique (prior_auth_id, code),
  foreign key (tenant_id, practice_id, prior_auth_id) references prior_auth (tenant_id, practice_id, id),
  constraint prior_auth_line_units check (used_units <= coalesce(approved_units, 0))
);

create table prior_auth_answer (
  id uuid primary key default uuidv7(),
  prior_auth_id uuid not null,
  tenant_id uuid not null,
  practice_id uuid not null,
  at timestamptz not null,
  state text not null check (state in ('PENDED', 'APPROVED', 'PARTIAL', 'DENIED', 'FAILED', 'CANCELLED', 'EXPIRED')),
  auth_number varchar(50),
  reason_code varchar(100),
  trouble text,
  said_by uuid,
  counted boolean not null,
  foreign key (tenant_id, practice_id, prior_auth_id) references prior_auth (tenant_id, practice_id, id)
);

create index prior_auth_answer_list on prior_auth_answer (prior_auth_id, id desc);

select platform.enable_tenant_rls('prior_auth', true);
select platform.enable_tenant_rls('prior_auth_line', true);
select platform.enable_tenant_rls('prior_auth_answer', true);

grant select, insert, update on prior_auth, prior_auth_line to billing_app;
grant select, insert on prior_auth_answer to billing_app;
