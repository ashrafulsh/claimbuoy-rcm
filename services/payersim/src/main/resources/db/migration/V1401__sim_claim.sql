create table sim_claim (
  id bigint generated always as identity primary key,
  file_id uuid not null references sim_file (id),
  partner text not null references sim_mailbox (partner),
  member_id text not null check (length(member_id) between 1 and 80),
  pcn text not null check (length(pcn) between 1 and 38),
  frequency text not null check (frequency ~ '^[0-9]$'),
  payer_ref text not null generated always as ('ZZC' || lpad(id::text, 10, '0')) stored,
  charge_cents bigint not null check (charge_cents >= 0),
  received_at timestamptz not null default now(),
  answer_state text not null default 'WAITING' check (answer_state in ('WAITING', 'ANSWERED'))
);
create index sim_claim_by_file on sim_claim (file_id);
create index sim_claim_last on sim_claim (partner, id desc);
create index sim_file_last on sim_file (partner, id desc);

grant select, insert, update on sim_claim to payersim_app;
