create table deposit (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  deposit_date date not null,
  amount_cents bigint not null check (amount_cents > 0),
  reference varchar(50) not null check (reference <> ''),
  state text not null default 'OPEN' check (state in ('OPEN', 'MATCHED')),
  attempt integer not null default 1 check (attempt >= 1),
  entry_id uuid,
  created_by uuid,
  created_at timestamptz not null default now(),
  unique (practice_id, reference, amount_cents, deposit_date),
  unique (tenant_id, practice_id, id),
  foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id),
  constraint deposit_booked check ((state = 'MATCHED') = (entry_id is not null))
);

create index deposit_list on deposit (practice_id, deposit_date desc, id desc);
create index deposit_open on deposit (practice_id, reference) where state = 'OPEN';

alter table remit_posting
  add foreign key (tenant_id, practice_id, deposit_id) references deposit (tenant_id, practice_id, id);

create unique index remit_posting_deposit on remit_posting (deposit_id) where deposit_id is not null;
create index remit_posting_trace on remit_posting (practice_id, trace_no);
create index remit_posting_without_deposit on remit_posting (practice_id, total_cents, payment_date)
  where deposit_id is null and total_cents > 0;

select platform.enable_tenant_rls('deposit', true);

grant select, insert, update on deposit to ledger_app;
