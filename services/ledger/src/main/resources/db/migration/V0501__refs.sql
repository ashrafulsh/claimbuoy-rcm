create table role_map_ref (
  id uuid primary key,
  tenant_id uuid not null,
  payer_id uuid,
  group_code text not null check (group_code in ('PROVIDER', 'PATIENT', 'OTHER_PAYER')),
  reason_code text not null,
  role text not null,
  version integer not null,
  unique nulls not distinct (tenant_id, payer_id, group_code, reason_code)
);

select platform.enable_tenant_rls('role_map_ref', false);

grant select, insert, update on role_map_ref to ledger_app;
