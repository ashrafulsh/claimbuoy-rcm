create table partner (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  name text not null check (length(name) between 1 and 60),
  payer_ids uuid[] not null default '{}' check (cardinality(payer_ids) <= 200),
  sender_id text not null check (sender_id ~ '^[A-Z0-9]{2,15}$'),
  receiver_id text not null check (receiver_id ~ '^[A-Z0-9]{2,15}$'),
  base_url text not null check (length(base_url) between 1 and 200),
  secret_enc bytea not null,
  poll_seconds integer not null check (poll_seconds between 30 and 3600),
  status text not null default 'ACTIVE' check (status in ('ACTIVE', 'INACTIVE')),
  next_poll_at timestamptz not null default now(),
  polled_until timestamptz,
  last_contact_at timestamptz,
  trouble text,
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, id),
  constraint partner_name_once unique (tenant_id, name)
);
create index partner_due on partner (tenant_id, next_poll_at) where status = 'ACTIVE';

create table control_counter (
  tenant_id uuid not null,
  partner_id uuid not null,
  kind text not null check (kind in ('ISA', 'GS', 'ST')),
  last bigint not null check (last between 1 and 999999999),
  primary key (partner_id, kind),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id)
);

select platform.enable_tenant_rls('partner', false);
select platform.enable_tenant_rls('control_counter', false);

grant select, insert, update on partner, control_counter to edi_app;
