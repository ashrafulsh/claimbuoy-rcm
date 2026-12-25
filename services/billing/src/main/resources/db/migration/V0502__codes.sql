create table code_set (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  kind text not null check (kind in (
    'PROCEDURE', 'MODIFIER', 'DIAGNOSIS', 'ADJUSTMENT_REASON', 'REMARK', 'CLAIM_STATUS_CATEGORY',
    'CLAIM_STATUS', 'SERVICE_TYPE', 'PLACE_OF_SERVICE', 'AUTH_REASON', 'PAIR_EDIT', 'UNIT_EDIT')),
  name text not null check (length(name) between 1 and 120),
  version text not null check (version ~ '^[A-Za-z0-9._-]{1,30}$'),
  effective daterange not null check (not isempty(effective) and not lower_inf(effective)),
  source text not null check (length(source) between 1 and 200),
  licence_attested_by text not null check (length(licence_attested_by) between 1 and 120),
  licence_attested_at timestamptz not null,
  status text not null default 'UPLOADED' check (status in ('UPLOADED', 'CHECKED', 'ACTIVE', 'RETIRED', 'REFUSED')),
  loading uuid,
  loading_since timestamptz,
  row_count bigint not null default 0,
  bad_rows jsonb not null default '[]',
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, kind, version),
  unique (tenant_id, id),
  constraint code_set_one_at_a_time exclude using gist (tenant_id with =, kind with =, effective with &&)
    where (status = 'ACTIVE')
);

create table code_entry (
  tenant_id uuid not null,
  code_set_id uuid not null,
  code text collate "C" not null check (length(code) between 1 and 20),
  effective daterange not null check (not isempty(effective)),
  description text not null check (length(description) between 1 and 500),
  search tsvector not null generated always as (to_tsvector('english', description)) stored,
  primary key (code_set_id, code, effective),
  foreign key (tenant_id, code_set_id) references code_set (tenant_id, id)
);

create index code_entry_prefix on code_entry (code_set_id, lower(code) text_pattern_ops);
create index code_entry_search on code_entry using gin (search);

create table code_pair_edit (
  tenant_id uuid not null,
  code_set_id uuid not null,
  column_one text collate "C" not null check (length(column_one) between 1 and 20),
  column_two text collate "C" not null check (length(column_two) between 1 and 20),
  effective daterange not null check (not isempty(effective)),
  modifier_allowed boolean not null,
  primary key (code_set_id, column_one, column_two, effective)
);

create table code_unit_edit (
  tenant_id uuid not null,
  code_set_id uuid not null,
  code text collate "C" not null check (length(code) between 1 and 20),
  max_units integer not null check (max_units between 0 and 99999),
  basis text not null check (basis in ('LINE', 'DAY')),
  primary key (code_set_id, code),
  foreign key (tenant_id, code_set_id) references code_set (tenant_id, id)
);

create table adjustment_role_map (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  payer_id uuid,
  group_code text not null check (group_code in ('PROVIDER', 'PATIENT', 'OTHER_PAYER')),
  reason_code text not null check (reason_code ~ '^[A-Z0-9]{1,5}$'),
  role text not null check (role in (
    'CONTRACTUAL', 'PATIENT_DEDUCTIBLE', 'PATIENT_COINSURANCE', 'PATIENT_COPAY', 'PATIENT_NONCOVERED',
    'DENIAL', 'PRIOR_PAYER', 'SEQUESTRATION')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  unique nulls not distinct (tenant_id, payer_id, group_code, reason_code)
);

select platform.enable_tenant_rls('code_set', false);
select platform.enable_tenant_rls('code_entry', false);
select platform.enable_tenant_rls('code_pair_edit', false);
select platform.enable_tenant_rls('code_unit_edit', false);
select platform.enable_tenant_rls('adjustment_role_map', false);

grant select, insert, update on code_set, adjustment_role_map to billing_app;
grant select, insert, delete on code_entry, code_pair_edit, code_unit_edit to billing_app;
