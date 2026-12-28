create table sim_debt (
  id uuid primary key default uuidv7(),
  partner text not null references sim_mailbox (partner),
  event_id uuid not null references sim_event (id),
  payer text not null,
  npi text not null,
  reason text not null check (reason in ('WO', 'FB')),
  reference text not null,
  cents bigint not null check (cents > 0),
  collected_at timestamptz
);
create index sim_debt_open on sim_debt (partner, id) where collected_at is null;

grant select, insert, update on sim_debt to payersim_app;
