create table audit_copy (
  tenant_id uuid not null,
  service text not null check (service in ('billing', 'edi', 'ledger', 'insight')),
  seq bigint not null check (seq > 0),
  at timestamptz not null,
  actor_id uuid,
  action text not null,
  entity_type text not null,
  entity_id uuid,
  practice_id uuid,
  outcome text not null check (outcome in ('OK', 'DENIED')),
  hash bytea not null check (length(hash) = 32),
  primary key (tenant_id, service, seq)
);

select platform.enable_tenant_rls('audit_copy', true);

grant select, insert on audit_copy to insight_app;
