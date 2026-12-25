create table patient_account (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  patient_id uuid not null unique,
  number text not null,
  status text not null check (status in ('ACTIVE', 'INACTIVE')),
  version integer not null,
  created_at timestamptz not null default now()
);

create index patient_account_list on patient_account (tenant_id, practice_id, number);

select platform.enable_tenant_rls('patient_account', true);

grant select, insert, update on patient_account to ledger_app;
