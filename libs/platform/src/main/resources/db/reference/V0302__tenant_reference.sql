create table tenant_ref (
  tenant_id uuid primary key,
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'SUSPENDED')),
  version integer not null default -1
);

create table practice_ref (
  practice_id uuid primary key,
  tenant_id uuid not null,
  code text not null,
  name text not null,
  npi text not null,
  time_zone text not null,
  version integer not null,
  unique (tenant_id, code)
);

select platform.enable_tenant_rls('practice_ref', true);

do $$
begin
  execute format('grant select, insert, update on tenant_ref, practice_ref to %I', current_database() || '_app');
end
$$;
