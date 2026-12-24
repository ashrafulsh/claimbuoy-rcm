create schema platform;

create function platform.enable_tenant_rls(target regclass, practice boolean, practice_column name default 'practice_id')
returns void language plpgsql as $$
begin
  execute format('alter table %s enable row level security', target);
  execute format('alter table %s force row level security', target);
  execute format(
    $policy$create policy tenant on %s
      using (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$policy$,
    target);
  if practice then
    execute format(
      $policy$create policy practice on %s as restrictive
        using (
          (select current_setting('app.practice_scope', true) = '*')
          or %I = any ((select string_to_array(nullif(current_setting('app.practice_scope', true), '*'), ',')::uuid[])::uuid[]))$policy$,
      target, practice_column);
  end if;
end
$$;

revoke all on function platform.enable_tenant_rls from public;

create table idempotency_key (
  tenant_id uuid not null,
  user_id uuid not null,
  key text not null check (length(key) between 1 and 64),
  request_hash bytea not null,
  response_code integer not null,
  response_headers jsonb not null,
  response_body text not null,
  expires_at timestamptz not null,
  primary key (tenant_id, user_id, key)
);

create index idempotency_key_expired on idempotency_key (tenant_id, expires_at);

select platform.enable_tenant_rls('idempotency_key', false);

do $$
begin
  execute format('grant select, insert, update, delete on idempotency_key to %I', current_database() || '_app');
  execute format('revoke select on idempotency_key from %I', current_database() || '_support');
end
$$;
