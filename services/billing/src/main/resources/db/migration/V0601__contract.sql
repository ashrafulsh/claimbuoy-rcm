create table contract (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  name text not null check (length(name) between 1 and 60),
  version integer not null check (version > 0),
  effective daterange not null check (not isempty(effective) and not lower_inf(effective)),
  status text not null default 'DRAFT' check (status in ('DRAFT', 'ACTIVE', 'ENDED')),
  mpr_percents numeric(7,4)[] not null
    check (cardinality(mpr_percents) between 1 and 5 and 0 <= all (mpr_percents) and 100 >= all (mpr_percents)),
  revision integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, practice_id, payer_id, version),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id),
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  constraint contract_one_at_a_time exclude using gist (practice_id with =, payer_id with =, effective with &&)
    where (status = 'ACTIVE')
);

create table fee_schedule (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  payer_id uuid not null,
  name text not null check (length(name) between 1 and 60),
  version text not null check (version ~ '^[A-Za-z0-9._-]{1,30}$'),
  effective daterange not null check (not isempty(effective) and not lower_inf(effective)),
  status text not null default 'UPLOADED' check (status in ('UPLOADED', 'CHECKED', 'ACTIVE', 'REFUSED')),
  loading uuid,
  loading_since timestamptz,
  row_count bigint not null default 0,
  bad_rows jsonb not null default '[]',
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, payer_id, name, version),
  unique (tenant_id, id),
  foreign key (tenant_id, payer_id) references payer (tenant_id, id)
);

create table fee_schedule_line (
  tenant_id uuid not null,
  fee_schedule_id uuid not null,
  code text collate "C" not null check (length(code) between 1 and 20),
  modifier text collate "C" not null default '' check (modifier ~ '^([A-Z0-9]{2})?$'),
  place_of_service text collate "C" not null default '' check (place_of_service ~ '^([A-Z0-9]{2})?$'),
  amount_cents bigint not null check (amount_cents between 0 and 9999999999),
  primary key (fee_schedule_id, code, modifier, place_of_service),
  foreign key (tenant_id, fee_schedule_id) references fee_schedule (tenant_id, id)
);

create table contract_term (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  contract_id uuid not null,
  priority integer not null check (priority between 1 and 9999),
  code_match jsonb not null check (jsonb_typeof(code_match) = 'array' and jsonb_array_length(code_match) > 0),
  method text not null,
  fee_schedule_id uuid,
  percent numeric(7,4) check (percent >= 0),
  flat_cents bigint check (flat_cents between 0 and 9999999999),
  lesser_of_charge boolean not null,
  multiple_procedure_group text check (multiple_procedure_group ~ '^[A-Z0-9]{1,10}$'),
  unique (contract_id, priority),
  foreign key (tenant_id, practice_id, contract_id) references contract (tenant_id, practice_id, id),
  foreign key (tenant_id, fee_schedule_id) references fee_schedule (tenant_id, id),
  constraint contract_term_method check (case method
    when 'FEE_SCHEDULE' then fee_schedule_id is not null and percent is not null and flat_cents is null
    when 'PERCENT_OF_CHARGE' then fee_schedule_id is null and percent is not null and flat_cents is null
    when 'FLAT' then fee_schedule_id is null and percent is null and flat_cents is not null
    else false end)
);

select platform.enable_tenant_rls('contract', true);
select platform.enable_tenant_rls('contract_term', true);
select platform.enable_tenant_rls('fee_schedule', false);
select platform.enable_tenant_rls('fee_schedule_line', false);

grant select, insert, update on contract, fee_schedule to billing_app;
grant select, insert, delete on contract_term, fee_schedule_line to billing_app;
