create table scrub_rule_set (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  number integer not null check (number >= 1),
  state text not null default 'DRAFT' check (state in ('DRAFT', 'PUBLISHED', 'RETIRED')),
  effective_from date,
  note text check (length(note) between 1 and 200),
  version integer not null default 0,
  created_by uuid,
  created_at timestamptz not null default now(),
  published_by uuid,
  published_at timestamptz,
  unique (tenant_id, number),
  unique (tenant_id, id),
  constraint scrub_rule_set_published
    check ((state = 'DRAFT') = (published_at is null) and (state = 'DRAFT') = (effective_from is null))
);

create unique index scrub_rule_set_one_of_a_day on scrub_rule_set (tenant_id, effective_from)
  where state = 'PUBLISHED';

create table scrub_rule (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  rule_set_id uuid not null,
  code text collate "C" not null check (code ~ '^[A-Z][A-Z0-9]{1,9}-[0-9]{3}$'),
  name text not null check (length(name) between 1 and 80),
  severity text not null check (severity in ('ERROR', 'WARNING')),
  scope jsonb not null check (jsonb_typeof(scope) = 'object'),
  condition jsonb not null check (jsonb_typeof(condition) = 'object'),
  message text not null check (length(message) between 1 and 300),
  fix_text text not null check (length(fix_text) between 1 and 300),
  target text not null check (target in (
    'PATIENT', 'COVERAGE', 'ELIGIBILITY', 'AUTHORIZATION', 'VISIT', 'DIAGNOSES', 'LINE')),
  unique (rule_set_id, code),
  unique (tenant_id, id),
  foreign key (tenant_id, rule_set_id) references scrub_rule_set (tenant_id, id)
);

create table scrub_test_run (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  rule_set_id uuid not null,
  set_version integer not null,
  state text not null default 'RUNNING' check (state in ('RUNNING', 'DONE', 'FAILED')),
  encounters integer not null default 0,
  results jsonb not null default '[]',
  requested_by uuid,
  requested_at timestamptz not null default now(),
  finished_at timestamptz,
  foreign key (tenant_id, rule_set_id) references scrub_rule_set (tenant_id, id),
  constraint scrub_test_run_finished check ((state = 'RUNNING') = (finished_at is null))
);

create index scrub_test_run_of_set on scrub_test_run (rule_set_id, id desc);

create table scrub_run (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  encounter_id uuid not null,
  service_date date not null,
  claim_id uuid,
  rule_set_id uuid not null,
  set_number integer not null,
  subject_hash char(64) not null,
  content_hash char(64) not null,
  first_pass boolean not null default false,
  is_latest boolean not null default true,
  errors integer not null check (errors >= 0),
  warnings integer not null check (warnings >= 0),
  micros integer not null check (micros >= 0),
  at timestamptz not null default now(),
  unique (encounter_id, set_number, subject_hash),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, encounter_id) references encounter (tenant_id, practice_id, id),
  foreign key (tenant_id, rule_set_id) references scrub_rule_set (tenant_id, id)
);

create unique index scrub_run_latest on scrub_run (encounter_id) where is_latest;
create index scrub_run_worklist on scrub_run (practice_id, service_date)
  where is_latest and errors + warnings > 0;

create table scrub_finding (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  scrub_run_id uuid not null,
  rule_id uuid not null,
  code text collate "C" not null,
  severity text not null check (severity in ('ERROR', 'WARNING')),
  line_no smallint check (line_no between 1 and 50),
  inputs jsonb not null check (jsonb_typeof(inputs) = 'object'),
  message text not null check (length(message) between 1 and 4000),
  state text not null default 'OPEN' check (state in ('OPEN', 'OVERRIDDEN')),
  override_reason text check (length(override_reason) between 1 and 200),
  override_by uuid,
  override_at timestamptz,
  content_hash char(64) not null,
  foreign key (tenant_id, practice_id, scrub_run_id) references scrub_run (tenant_id, practice_id, id),
  foreign key (tenant_id, rule_id) references scrub_rule (tenant_id, id),
  constraint scrub_finding_override check (
    (state = 'OVERRIDDEN') = (override_reason is not null)
    and (state = 'OVERRIDDEN') = (override_by is not null)
    and (state = 'OVERRIDDEN') = (override_at is not null)
    and (state = 'OPEN' or severity = 'ERROR'))
);

create index scrub_finding_of_run on scrub_finding (scrub_run_id);

create function rule_of_a_draft() returns trigger language plpgsql as $$
declare
  kept text;
begin
  select state into kept from scrub_rule_set
   where id = case when tg_op = 'DELETE' then old.rule_set_id else new.rule_set_id end for share;
  if kept <> 'DRAFT' or tg_op = 'UPDATE' and new.rule_set_id <> old.rule_set_id then
    raise exception 'the rules of a published set never change' using errcode = 'restrict_violation';
  end if;
  return coalesce(new, old);
end
$$;

create function rule_set_goes_forward() returns trigger language plpgsql as $$
begin
  if new.number <> old.number
      or old.state = 'RETIRED'
      or old.state = 'PUBLISHED' and (new.state <> 'RETIRED'
          or (to_jsonb(new) - 'state') is distinct from (to_jsonb(old) - 'state')) then
    raise exception 'a published set of rules never changes' using errcode = 'restrict_violation';
  end if;
  return new;
end
$$;

create function finding_keeps_its_words() returns trigger language plpgsql as $$
begin
  if old.state <> 'OPEN'
      or (to_jsonb(new) - '{state,override_reason,override_by,override_at}'::text[])
         is distinct from
         (to_jsonb(old) - '{state,override_reason,override_by,override_at}'::text[]) then
    raise exception 'a finding never changes' using errcode = 'restrict_violation';
  end if;
  return new;
end
$$;

create trigger scrub_rule_of_a_draft before insert or update or delete on scrub_rule
  for each row execute function rule_of_a_draft();
create trigger scrub_rule_set_only_forward before update on scrub_rule_set
  for each row execute function rule_set_goes_forward();
create trigger scrub_finding_only_override before update on scrub_finding
  for each row execute function finding_keeps_its_words();

select platform.enable_tenant_rls('scrub_rule_set', false);
select platform.enable_tenant_rls('scrub_rule', false);
select platform.enable_tenant_rls('scrub_test_run', false);
select platform.enable_tenant_rls('scrub_run', true);
select platform.enable_tenant_rls('scrub_finding', true);

grant select, insert, update on scrub_rule_set, scrub_test_run to billing_app;
grant select, insert, update, delete on scrub_rule to billing_app;
grant select, insert, update (is_latest) on scrub_run to billing_app;
grant select, insert, update (state, override_reason, override_by, override_at)
  on scrub_finding to billing_app;
