create table sim_mailbox (
  partner text primary key check (partner ~ '^[a-z0-9-]{1,40}$'),
  rejects_envelopes boolean not null default false
);

create table sim_file (
  id uuid primary key default uuidv7(),
  partner text not null references sim_mailbox (partner),
  direction text not null check (direction in ('IN', 'OUT')),
  name text not null check (length(name) between 1 and 200),
  sender text,
  control_no integer,
  sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
  body bytea not null,
  created_at timestamptz not null default now(),
  confirmed_at timestamptz,
  check (direction = 'OUT' or (sender is not null and control_no is not null))
);
create unique index sim_file_taken_once on sim_file (partner, sender, control_no) where direction = 'IN';
create index sim_file_by_name on sim_file (partner, name) where direction = 'IN';
create index sim_file_waiting on sim_file (partner, id) where direction = 'OUT' and confirmed_at is null;
create index sim_file_last_out on sim_file (partner, id desc) where direction = 'OUT';

create sequence sim_control_no minvalue 1 maxvalue 999999999 cycle;

create table sim_event (
  id uuid primary key default uuidv7(),
  partner text not null references sim_mailbox (partner),
  kind text not null check (kind in ('SYNTAX_ANSWER', 'ENVELOPE_REFUSAL')),
  due_at timestamptz not null,
  name text not null,
  payload bytea not null,
  done_at timestamptz
);
create index sim_event_due on sim_event (due_at) where done_at is null;
create index sim_event_waiting on sim_event (partner) where done_at is null;

grant select, insert, update on sim_mailbox, sim_file, sim_event to payersim_app;
grant usage on sequence sim_control_no to payersim_app;
