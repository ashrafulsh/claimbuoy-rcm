create table gl_account (
  code smallint primary key,
  name text not null unique,
  kind text not null check (kind in ('ASSET', 'LIABILITY', 'INCOME', 'INCOME_REDUCTION', 'EXPENSE')),
  normal_side text not null check (normal_side in ('DEBIT', 'CREDIT'))
);

insert into gl_account (code, name, kind, normal_side) values
  (1010, 'BANK', 'ASSET', 'DEBIT'),
  (1020, 'ERA_CLEARING', 'ASSET', 'DEBIT'),
  (1100, 'AR_INSURANCE', 'ASSET', 'DEBIT'),
  (1200, 'AR_PATIENT', 'ASSET', 'DEBIT'),
  (2100, 'UNAPPLIED_INSURANCE', 'LIABILITY', 'CREDIT'),
  (2200, 'PATIENT_UNAPPLIED', 'LIABILITY', 'CREDIT'),
  (2300, 'PAYER_RECOVERY', 'LIABILITY', 'CREDIT'),
  (2310, 'PAYER_CARRY_FORWARD', 'LIABILITY', 'CREDIT'),
  (2400, 'REFUNDS_PAYABLE', 'LIABILITY', 'CREDIT'),
  (4000, 'CHARGES', 'INCOME', 'CREDIT'),
  (4100, 'CONTRACTUAL', 'INCOME_REDUCTION', 'DEBIT'),
  (4110, 'GOVERNMENT_REDUCTION', 'INCOME_REDUCTION', 'DEBIT'),
  (4200, 'WRITE_OFF', 'INCOME_REDUCTION', 'DEBIT'),
  (4210, 'BAD_DEBT', 'INCOME_REDUCTION', 'DEBIT'),
  (4300, 'INTEREST', 'INCOME', 'CREDIT'),
  (5100, 'PROVIDER_LEVEL', 'EXPENSE', 'DEBIT');

create table journal_entry (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  kind text not null,
  effective_on date not null check (effective_on between '1990-01-01' and '2200-01-31'),
  original_date date check (original_date <> effective_on),
  source_type text not null,
  source_id uuid not null,
  attempt integer not null default 1 check (attempt >= 1),
  reverses_entry_id uuid unique,
  reason text,
  line_count smallint not null check (line_count >= 2),
  actor_id uuid,
  trace_id text,
  posted_at timestamptz not null default now(),
  constraint journal_entry_once unique (tenant_id, source_type, source_id, kind, attempt),
  constraint journal_entry_owner unique (id, tenant_id, practice_id),
  foreign key (reverses_entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id)
);

create index journal_entry_list on journal_entry (tenant_id, practice_id, effective_on desc, id desc);

create table journal_line (
  entry_id uuid not null,
  no smallint not null check (no >= 1),
  tenant_id uuid not null,
  practice_id uuid not null,
  account_code smallint not null references gl_account,
  amount_cents bigint not null check (amount_cents <> 0),
  charge_line_id uuid,
  encounter_id uuid,
  claim_id uuid,
  payer_id uuid,
  patient_account_id uuid,
  remittance_id uuid,
  service_date date,
  primary key (entry_id, no),
  constraint journal_line_owner foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id)
);

create index journal_line_charge on journal_line (tenant_id, charge_line_id) where charge_line_id is not null;
create index journal_line_encounter on journal_line (tenant_id, encounter_id) where encounter_id is not null;
create index journal_line_claim on journal_line (tenant_id, claim_id) where claim_id is not null;
create index journal_line_account on journal_line (tenant_id, account_code, practice_id, entry_id);

create function journal_entry_balanced() returns trigger language plpgsql as $$
declare
  entry uuid;
  expected smallint;
  found record;
begin
  if tg_table_name = 'journal_line' then
    entry := new.entry_id;
    if exists (select from journal_line where entry_id = entry and no > new.no) then
      return null;
    end if;
  else
    entry := new.id;
  end if;
  select line_count into expected from journal_entry where id = entry;
  select count(*) as lines, max(no) as last, coalesce(sum(amount_cents), 0) as cents
    into found from journal_line where entry_id = entry;
  if expected is null or found.lines <> expected or found.last <> expected
      or found.cents <> 0 then
    raise exception 'journal entry % is not balanced: % of % lines, % cents',
      entry, found.lines, coalesce(expected, 0), found.cents
      using errcode = 'check_violation', constraint = 'journal_entry_balanced';
  end if;
  return null;
end
$$;

create constraint trigger journal_entry_balanced after insert on journal_entry
  deferrable initially deferred for each row execute function journal_entry_balanced();
create constraint trigger journal_line_balanced after insert on journal_line
  deferrable initially deferred for each row execute function journal_entry_balanced();

create function balance_key(account smallint, practice uuid, charge_line uuid, payer uuid, patient_account uuid)
returns text language sql immutable as $$
  select case
    when account = 1100 then charge_line || ':' || payer
    when account = 1200 then charge_line || ':' || patient_account
    when account = 2200 then patient_account::text
    when account in (2100, 2300, 2310) then practice || ':' || payer
    else practice::text
  end
$$;

create table account_balance (
  tenant_id uuid not null,
  practice_id uuid not null,
  account_code smallint not null references gl_account,
  dim_key text not null,
  charge_line_id uuid,
  payer_id uuid,
  patient_account_id uuid,
  service_date date,
  balance_cents bigint not null,
  updated_at timestamptz not null default now(),
  primary key (tenant_id, account_code, dim_key)
);

create index account_balance_open on account_balance (practice_id, account_code, service_date) where balance_cents <> 0;
create index account_balance_charge on account_balance (tenant_id, charge_line_id) where charge_line_id is not null;

create table fiscal_period (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  month date not null check (month = date_trunc('month', month)::date),
  state text not null default 'OPEN' check (state in ('OPEN', 'CLOSED')),
  version integer not null default 0,
  closed_by uuid,
  closed_at timestamptz,
  reopen_reason text,
  unique (practice_id, month),
  check ((state = 'CLOSED') = (closed_at is not null))
);

create table period_reopening (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  period_id uuid not null references fiscal_period,
  reason text not null,
  actor_id uuid not null,
  reopened_at timestamptz not null default now()
);

create table ledger_check (
  tenant_id uuid not null,
  checked_at timestamptz not null,
  difference_cents numeric not null,
  ok boolean generated always as (difference_cents = 0) stored,
  primary key (tenant_id, checked_at)
);

select platform.enable_tenant_rls('journal_entry', true);
select platform.enable_tenant_rls('journal_line', true);
select platform.enable_tenant_rls('account_balance', true);
select platform.enable_tenant_rls('fiscal_period', true);
select platform.enable_tenant_rls('period_reopening', true);
select platform.enable_tenant_rls('ledger_check', false);

grant select on gl_account to ledger_app;
grant select, insert on journal_entry, journal_line, period_reopening to ledger_app;
grant select, insert, update on account_balance, fiscal_period to ledger_app;
grant select, insert, delete on ledger_check to ledger_app;
