alter table remit_posting
  drop constraint remit_posting_state_check,
  add constraint remit_posting_state_check
    check (state in ('STAGING', 'POSTING', 'POSTED', 'POSTED_WITH_EXCEPTIONS', 'POSTED_WITH_DIFFERENCE',
      'UNPOSTING', 'UNPOSTED'));

drop index remit_posting_open;
create index remit_posting_open on remit_posting (tenant_id, state_at)
  where state in ('STAGING', 'POSTING', 'POSTED_WITH_DIFFERENCE', 'UNPOSTING');

alter table remit_posting add column unpost_reason text;

alter table provider_adjustment
  drop constraint provider_adjustment_state_check,
  add constraint provider_adjustment_state_check
    check (state in ('PARKED', 'OPEN', 'LINKED', 'REVIEW', 'DONE', 'UNPOSTED'));

create index provider_adjustment_list on provider_adjustment (practice_id, id desc);
create index provider_adjustment_linked on provider_adjustment (linked_posting_id) where linked_posting_id is not null;

create index posting_exception_posting on posting_exception (remit_claim_posting_id);
create index payer_carry_forward_opened on payer_carry_forward (opened_by_remittance);

create table approval_request (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  kind text not null check (kind in ('UNPOST_CLAIM', 'UNPOST_FILE', 'POST_BY_HAND', 'ACCEPT_TAKEBACK', 'WRITE_OFF', 'REFUND')),
  subject_type text not null check (subject_type in ('CLAIM_POSTING', 'REMITTANCE', 'POSTING_EXCEPTION')),
  subject_id uuid not null,
  amount_cents bigint not null check (amount_cents >= 0),
  detail jsonb not null default '{}' check (jsonb_typeof(detail) = 'object'),
  reason text not null check (reason <> ''),
  state text not null default 'OPEN' check (state in ('OPEN', 'APPROVED', 'REFUSED', 'STALE', 'CANCELLED')),
  requested_by uuid not null,
  requested_at timestamptz not null default now(),
  decided_by uuid,
  decided_at timestamptz,
  decision_note text,
  constraint approval_request_second_person check (decided_by is null or decided_by <> requested_by),
  constraint approval_request_decided check ((decided_at is not null) = (state <> 'OPEN')),
  constraint approval_request_by_a_person check (state not in ('APPROVED', 'REFUSED', 'STALE') or decided_by is not null)
);

create unique index approval_request_once on approval_request (kind, subject_id) where state = 'OPEN';
create index approval_request_list on approval_request (practice_id, state, id);

select platform.enable_tenant_rls('approval_request', true);

grant select, insert, update on approval_request to ledger_app;
