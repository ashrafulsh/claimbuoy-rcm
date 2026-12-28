create sequence ledger_order_seq;
grant usage on sequence ledger_order_seq to ledger_app;

alter table journal_entry add column posted_seq bigint not null default nextval('ledger_order_seq');

alter table remit_claim_posting
  add column pcn text generated always as (payload ->> 'pcn') stored,
  add column posted_seq bigint,
  add column decided_lines uuid[] not null default '{}',
  add column reverses_posting_id uuid,
  add column cancels_posting_id uuid,
  add column note text,
  drop constraint remit_claim_posting_state_check,
  add constraint remit_claim_posting_state_check
    check (state in ('STAGED', 'POSTED', 'PARKED', 'NO_MONEY', 'UNPOSTED', 'REVERSED', 'CANCELLED')),
  add foreign key (tenant_id, practice_id, reverses_posting_id) references remit_claim_posting (tenant_id, practice_id, id),
  add foreign key (tenant_id, practice_id, cancels_posting_id) references remit_claim_posting (tenant_id, practice_id, id);

alter table remit_claim_posting no force row level security;
alter table posting_exception no force row level security;
update remit_claim_posting posting
   set posted_seq = nextval('ledger_order_seq'),
       decided_lines = case
         when exists (
           select from posting_exception
            where remit_claim_posting_id = posting.id and reason = 'ALREADY_DECIDED'
              and solution in ('OVERPAYMENT_ACCEPTED', 'POSTED_BY_HAND'))
           then '{}' else charge_lines end
 where state in ('POSTED', 'NO_MONEY');
alter table remit_claim_posting force row level security;
alter table posting_exception force row level security;

alter table remit_claim_posting
  add constraint remit_claim_posting_order
    check (state not in ('POSTED', 'NO_MONEY', 'REVERSED') or posted_seq is not null);

create unique index remit_claim_posting_reverses on remit_claim_posting (reverses_posting_id)
  where reverses_posting_id is not null and state <> 'UNPOSTED';
create unique index remit_claim_posting_cancels on remit_claim_posting (cancels_posting_id)
  where cancels_posting_id is not null and state <> 'UNPOSTED';
create index remit_claim_posting_pccn on remit_claim_posting (practice_id, pccn) where pccn is not null;
create index remit_claim_posting_pcn on remit_claim_posting (practice_id, pcn);

alter table posting_exception
  drop constraint posting_exception_reason_check,
  add constraint posting_exception_reason_check
    check (reason in ('REVERSAL', 'CLAIM_NOT_FOUND', 'LINE_NOT_FOUND', 'HELD_BY_CHECK', 'CHARGE_DIFFERS',
      'UNMAPPED_CODE', 'PRIOR_PAYER', 'ALREADY_DECIDED', 'WOULD_OVERPAY', 'PROVIDER_LEVEL',
      'REVERSAL_DIFFERS', 'REVERSAL_WITHOUT_ORIGINAL', 'UNPOSTED'));

create index posting_exception_reversal on posting_exception (tenant_id, remittance_id)
  where state = 'OPEN' and reason in ('REVERSAL', 'REVERSAL_WITHOUT_ORIGINAL', 'HELD_BY_CHECK');
create index posting_exception_provider on posting_exception (tenant_id, remittance_id)
  where state = 'OPEN' and reason = 'PROVIDER_LEVEL';

create table transfer (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  charge_line_id uuid not null,
  from_account smallint not null references gl_account,
  from_payer_id uuid,
  to_account smallint not null references gl_account,
  to_payer_id uuid,
  amount_cents bigint not null check (amount_cents > 0),
  reason text not null,
  created_by uuid,
  entry_id uuid not null,
  foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id)
);

create index transfer_line on transfer (tenant_id, charge_line_id);

create table line_undo (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  charge_line_id uuid not null,
  undoes_entry_id uuid not null,
  amount_cents bigint not null check (amount_cents > 0),
  cause_type text not null,
  cause_id uuid not null,
  cause_attempt integer not null default 1 check (cause_attempt >= 1),
  auto boolean not null default false,
  entry_id uuid not null,
  reversed_by_entry uuid,
  unique (undoes_entry_id, charge_line_id, cause_type, cause_id, cause_attempt),
  foreign key (undoes_entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id),
  foreign key (entry_id, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id),
  foreign key (reversed_by_entry, tenant_id, practice_id) references journal_entry (id, tenant_id, practice_id)
);

create function line_undo_not_above() returns trigger language plpgsql as $$
declare
  moved bigint;
  undone bigint;
begin
  perform pg_advisory_xact_lock(hashtextextended('undo ' || new.undoes_entry_id, 0));
  select sum(amount_cents) into moved from journal_line
   where entry_id = new.undoes_entry_id and charge_line_id = new.charge_line_id and amount_cents > 0;
  select sum(amount_cents) into undone from line_undo
   where undoes_entry_id = new.undoes_entry_id and charge_line_id = new.charge_line_id
     and reversed_by_entry is null;
  if undone > coalesce(moved, 0) then
    raise exception 'line_undo_not_above: % of % cents of entry % are undone',
      undone, coalesce(moved, 0), new.undoes_entry_id
      using errcode = 'check_violation', constraint = 'line_undo_not_above';
  end if;
  return null;
end
$$;

create trigger line_undo_not_above after insert or update on line_undo
  for each row execute function line_undo_not_above();

create table ledger_task (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  kind text not null check (kind in ('WAIT_CORRECTION', 'TAKEBACK_UNKNOWN', 'CARRY_FORWARD_OPEN',
    'PROVIDER_LEVEL_REVIEW', 'WRITE_OFF_BACK', 'PATIENT_BELOW_ZERO', 'PAYER_BELOW_ZERO',
    'REFUND_OF_BOUNCED_PAYMENT', 'PAID_BACK_TWICE', 'REFUND_STOPPED', 'VOID_WITH_MONEY',
    'REFUND_OR_BALANCE', 'LATE_COVERAGE_PAID')),
  subject_type text not null check (subject_type in ('CLAIM', 'CHARGE_LINE', 'PROVIDER_ADJUSTMENT', 'REMITTANCE')),
  subject_id uuid not null,
  payer_id uuid,
  due_on date,
  state text not null default 'OPEN' check (state in ('OPEN', 'DONE')),
  note text,
  closed_by uuid,
  created_at timestamptz not null default now()
);

create unique index ledger_task_once on ledger_task (kind, subject_id) where state = 'OPEN';
create index ledger_task_list on ledger_task (practice_id, state, kind, created_at);

alter table provider_adjustment
  add column linked_posting_id uuid,
  add foreign key (tenant_id, practice_id, linked_posting_id) references remit_claim_posting (tenant_id, practice_id, id);

create index provider_adjustment_open on provider_adjustment (practice_id, payer_id) where state in ('OPEN', 'REVIEW');

create table payer_carry_forward (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  opened_by_remittance uuid not null,
  closed_by_remittance uuid,
  amount_cents bigint not null check (amount_cents > 0),
  foreign key (tenant_id, practice_id, opened_by_remittance) references remit_posting (tenant_id, practice_id, remittance_id),
  foreign key (tenant_id, practice_id, closed_by_remittance) references remit_posting (tenant_id, practice_id, remittance_id)
);

create index payer_carry_forward_open on payer_carry_forward (practice_id, payer_id) where closed_by_remittance is null;

select platform.enable_tenant_rls('transfer', true);
select platform.enable_tenant_rls('line_undo', true);
select platform.enable_tenant_rls('ledger_task', true);
select platform.enable_tenant_rls('payer_carry_forward', true);

grant select, insert on transfer to ledger_app;
grant select, insert, update on line_undo, ledger_task, payer_carry_forward to ledger_app;
