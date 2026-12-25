create extension if not exists btree_gist;

create table payer_ref (
  payer_id uuid primary key,
  tenant_id uuid not null,
  electronic_id text not null,
  name text not null,
  kind text not null check (kind in ('COMMERCIAL', 'GOVERNMENT')),
  version integer not null
);

create table payer_rule_ref (
  id uuid primary key,
  tenant_id uuid not null,
  payer_id uuid not null references payer_ref,
  effective daterange not null check (not isempty(effective)),
  overpayment_days integer check (overpayment_days > 0),
  omits_pr_in_reversal boolean not null,
  constraint payer_rule_ref_one_at_a_time
    exclude using gist (tenant_id with =, payer_id with =, effective with &&)
);

select platform.enable_tenant_rls('payer_ref', false);
select platform.enable_tenant_rls('payer_rule_ref', false);

do $$
begin
  execute format('grant select, insert, update on payer_ref to %I', current_database() || '_app');
  execute format('grant select, insert, delete on payer_rule_ref to %I', current_database() || '_app');
end
$$;
