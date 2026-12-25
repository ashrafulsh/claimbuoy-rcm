create table sim_auth (
  id bigint generated always as identity primary key,
  partner text not null references sim_mailbox (partner),
  trace text not null check (length(trace) between 1 and 50),
  route text not null check (route in ('X12_278', 'FHIR')),
  member_id text not null check (length(member_id) between 1 and 80),
  services text not null check (length(services) between 1 and 2000),
  state text not null check (state in ('APPROVED', 'PARTIAL', 'DENIED')),
  pended_until timestamptz,
  created_at timestamptz not null default now(),
  unique (partner, trace)
);
create index sim_auth_last on sim_auth (partner, id desc);
create index sim_auth_pended on sim_auth (partner, pended_until) where pended_until is not null;

alter table sim_event drop constraint sim_event_kind_check;
alter table sim_event add constraint sim_event_kind_check
  check (kind in ('SYNTAX_ANSWER', 'ENVELOPE_REFUSAL', 'AUTHORIZATION_ANSWER'));

grant select, insert, update on sim_auth to payersim_app;
