create extension if not exists btree_gist;

alter table tenant_registry add column demo boolean not null default true;

create table provider (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  npi char(10) not null check (npi ~ '^[0-9]{10}$'),
  first_name text not null check (length(first_name) between 1 and 60),
  last_name text not null check (length(last_name) between 1 and 60),
  taxonomy text check (taxonomy ~ '^[A-Z0-9]{10}$'),
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'INACTIVE')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, practice_id, npi),
  unique (tenant_id, id),
  foreign key (tenant_id, practice_id) references practice (tenant_id, id)
);

create index provider_list on provider (tenant_id, last_name, first_name, id);

create table payer (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null references tenant_registry,
  electronic_id text not null check (electronic_id ~ '^[A-Z0-9]{2,20}$'),
  name text not null check (length(name) between 1 and 60),
  kind text not null check (kind in ('COMMERCIAL', 'GOVERNMENT')),
  claim_filing_indicator varchar(2) not null check (claim_filing_indicator ~ '^[A-Z0-9]{1,2}$'),
  supports_attachments boolean not null default false,
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'INACTIVE')),
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, electronic_id),
  unique (tenant_id, id)
);

create table payer_rule (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  payer_id uuid not null,
  effective daterange not null check (not isempty(effective) and not lower_inf(effective)),
  filing_unit text not null check (filing_unit in ('DAY', 'YEAR')),
  filing_value integer not null check (filing_value between 1 and 3650),
  secondary_filing_basis text not null check (secondary_filing_basis in ('PRIMARY_REMIT_DATE', 'SERVICE_DATE')),
  corrected_claim_policy text not null check (corrected_claim_policy in ('FREQ_7_8', 'NEW_CLAIM_ONLY')),
  corrected_filing_days integer not null check (corrected_filing_days between 1 and 3650),
  prior_auth_route text not null check (prior_auth_route in ('FHIR', 'X12_278', 'NONE')),
  appeal_levels jsonb not null check (jsonb_typeof(appeal_levels) = 'array'),
  notice_presumed_days integer not null check (notice_presumed_days between 0 and 60),
  overpayment_days integer check (overpayment_days between 1 and 3650),
  omits_pr_in_reversal boolean not null default false,
  created_at timestamptz not null default now(),
  created_by uuid,
  foreign key (tenant_id, payer_id) references payer (tenant_id, id),
  constraint payer_rule_one_at_a_time exclude using gist (payer_id with =, effective with &&)
);

create index payer_rule_list on payer_rule (tenant_id, payer_id);

select platform.enable_tenant_rls('provider', true);
select platform.enable_tenant_rls('payer', false);
select platform.enable_tenant_rls('payer_rule', false);

grant select, insert, update on provider, payer to billing_app;
grant select, insert, update, delete on payer_rule to billing_app;
