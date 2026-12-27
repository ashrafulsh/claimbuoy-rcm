alter table claim_line_ref add column modifiers text[] not null default '{}';

create table remit_posting (
  remittance_id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  trace_no varchar(50) not null,
  payment_date date not null,
  total_cents bigint not null check (total_cents >= 0),
  claim_count integer not null check (claim_count >= 0),
  staged integer not null default 0 check (staged between 0 and claim_count),
  posted integer not null default 0,
  parked integer not null default 0,
  told_at timestamptz,
  state text not null default 'STAGING'
    check (state in ('STAGING', 'POSTING', 'POSTED', 'POSTED_WITH_EXCEPTIONS', 'POSTED_WITH_DIFFERENCE', 'UNPOSTED')),
  state_at timestamptz not null default now(),
  deposit_id uuid,
  created_at timestamptz not null default now(),
  unique (tenant_id, practice_id, remittance_id),
  check (posted >= 0 and parked >= 0 and posted + parked <= claim_count),
  check (state = 'STAGING' or staged = claim_count)
);

create index remit_posting_list on remit_posting (practice_id, payment_date desc, remittance_id desc);
create index remit_posting_open on remit_posting (tenant_id, state_at) where state in ('STAGING', 'POSTING', 'POSTED_WITH_DIFFERENCE');

create table remit_claim_posting (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  remittance_id uuid not null,
  position integer not null check (position >= 1),
  claim_id uuid,
  pccn varchar(50),
  payload jsonb not null check (jsonb_typeof(payload) = 'object'),
  charge_lines uuid[] not null default '{}',
  attempt integer not null default 1 check (attempt >= 1),
  state text not null default 'STAGED'
    check (state in ('STAGED', 'POSTED', 'PARKED', 'NO_MONEY', 'UNPOSTED')),
  entry_id uuid,
  unique (remittance_id, position),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, remittance_id) references remit_posting (tenant_id, practice_id, remittance_id),
  foreign key (tenant_id, practice_id, claim_id) references claim_ref (tenant_id, practice_id, claim_id),
  foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id),
  constraint remit_claim_posting_booked check (state <> 'POSTED' or (entry_id is not null and claim_id is not null)),
  constraint remit_claim_posting_decided check (state not in ('POSTED', 'NO_MONEY') or cardinality(charge_lines) > 0)
);

create index remit_claim_posting_claim on remit_claim_posting (tenant_id, claim_id) where claim_id is not null;
create index remit_claim_posting_staged on remit_claim_posting (remittance_id, position) where state = 'STAGED';

create table provider_adjustment (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  remittance_id uuid not null,
  payer_id uuid not null,
  reason varchar(2) not null,
  reference varchar(50),
  amount_cents bigint not null,
  entry_id uuid,
  state text not null default 'PARKED' check (state in ('PARKED', 'OPEN', 'LINKED', 'REVIEW', 'DONE')),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, remittance_id) references remit_posting (tenant_id, practice_id, remittance_id),
  foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id)
);

create index provider_adjustment_remittance on provider_adjustment (remittance_id);

create table posting_exception (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  remit_claim_posting_id uuid,
  provider_adjustment_id uuid,
  remittance_id uuid not null,
  reason text not null check (reason in ('REVERSAL', 'CLAIM_NOT_FOUND', 'LINE_NOT_FOUND', 'HELD_BY_CHECK',
    'CHARGE_DIFFERS', 'UNMAPPED_CODE', 'PRIOR_PAYER', 'ALREADY_DECIDED', 'WOULD_OVERPAY', 'PROVIDER_LEVEL')),
  detail jsonb not null default '{}' check (jsonb_typeof(detail) = 'object'),
  amount_cents bigint not null,
  state text not null default 'OPEN' check (state in ('OPEN', 'SOLVED')),
  assigned_to uuid,
  solved_by uuid,
  solved_at timestamptz,
  solution text,
  created_at timestamptz not null default now(),
  foreign key (tenant_id, practice_id, remittance_id) references remit_posting (tenant_id, practice_id, remittance_id),
  foreign key (tenant_id, practice_id, remit_claim_posting_id) references remit_claim_posting (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, provider_adjustment_id) references provider_adjustment (tenant_id, practice_id, id),
  constraint posting_exception_subject check (num_nonnulls(remit_claim_posting_id, provider_adjustment_id) = 1),
  constraint posting_exception_solved check ((state = 'SOLVED') = (solved_at is not null and solution is not null))
);

create index posting_exception_list on posting_exception (practice_id, state, reason);
create index posting_exception_remittance on posting_exception (remittance_id);
create unique index posting_exception_of_claim on posting_exception (remit_claim_posting_id) where state = 'OPEN';
create unique index posting_exception_of_entry on posting_exception (provider_adjustment_id) where state = 'OPEN';

create index journal_line_cash on journal_line (tenant_id, remittance_id) where account_code = 1020 and remittance_id is not null;

select platform.enable_tenant_rls('remit_posting', true);
select platform.enable_tenant_rls('remit_claim_posting', true);
select platform.enable_tenant_rls('provider_adjustment', true);
select platform.enable_tenant_rls('posting_exception', true);

grant select, insert, update on remit_posting, remit_claim_posting, provider_adjustment, posting_exception to ledger_app;
