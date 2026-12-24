create table audit_log (
  tenant_id uuid not null,
  seq bigint not null check (seq > 0),
  id uuid not null,
  at timestamptz not null,
  actor_id uuid,
  actor_kind text not null check (actor_kind in ('USER', 'SERVICE', 'SYSTEM')),
  action text not null,
  entity_type text not null,
  entity_id uuid,
  practice_id uuid,
  outcome text not null check (outcome in ('OK', 'DENIED')),
  source_ip inet,
  detail jsonb not null,
  trace_id text,
  prev_hash bytea not null check (length(prev_hash) = 32),
  hash bytea not null check (length(hash) = 32),
  primary key (tenant_id, seq)
);

create table audit_chain_head (
  tenant_id uuid primary key,
  seq bigint not null default 0,
  hash bytea not null default decode(repeat('00', 32), 'hex') check (length(hash) = 32)
);

create function platform.move_audit_chain_forward() returns trigger language plpgsql as $$
begin
  if new.seq <= old.seq then
    raise exception 'the audit chain only grows: % after %', new.seq, old.seq;
  end if;
  return new;
end
$$;

revoke all on function platform.move_audit_chain_forward from public;

create trigger audit_chain_only_grows before update on audit_chain_head
  for each row execute function platform.move_audit_chain_forward();

create table data_key (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  purpose text not null check (purpose in ('field', 'file', 'transit', 'blind')),
  version integer not null check (version > 0),
  wrapped_key bytea not null,
  state text not null default 'ACTIVE' check (state in ('ACTIVE', 'RETIRING', 'RETIRED')),
  created_at timestamptz not null default now(),
  unique (tenant_id, purpose, version)
);

create unique index data_key_one_active on data_key (tenant_id, purpose) where state = 'ACTIVE';

select platform.enable_tenant_rls('audit_log', true);
select platform.enable_tenant_rls('audit_chain_head', false);
select platform.enable_tenant_rls('data_key', false);

do $$
declare
  app text := current_database() || '_app';
begin
  execute format('grant select, insert on audit_log to %I', app);
  execute format('grant select, insert (tenant_id), update (seq, hash) on audit_chain_head to %I', app);
  execute format('grant select, insert, update (state) on data_key to %I', app);
  execute format('revoke select on data_key from %I', current_database() || '_support');
end
$$;
