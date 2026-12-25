create table raw_file (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  partner_id uuid not null,
  direction text not null check (direction in ('IN', 'OUT')),
  partner_file_id text check (length(partner_file_id) between 1 and 100),
  partner_file_name text not null check (length(partner_file_name) between 1 and 200),
  sha256 bytea not null check (octet_length(sha256) = 32),
  size_bytes bigint not null check (size_bytes >= 0),
  state text not null check (state in ('RECEIVED', 'PROCESSING', 'PROCESSED', 'PROCESSED_WITH_ISSUES',
    'QUARANTINED', 'DUPLICATE_FILE', 'PREPARED', 'SENT', 'UNKNOWN')),
  reason text check (reason in ('CONTROL_NUMBER_REUSED', 'UNREADABLE', 'WRONG_PARTNER', 'TOO_LARGE',
    'TOO_MANY_PARTS', 'PROCESSING_FAILED', 'REFUSED_BY_PARTNER')),
  waived text[] not null default '{}',
  tries integer not null default 0,
  issue_count integer not null default 0,
  duplicate_of uuid references raw_file (id),
  control_no integer,
  lease_token uuid,
  lease_until timestamptz,
  received_at timestamptz not null default now(),
  confirmed_at timestamptz,
  processed_at timestamptz,
  unique (tenant_id, id),
  check ((state = 'QUARANTINED') = (reason is not null)),
  check ((state = 'DUPLICATE_FILE') = (duplicate_of is not null)),
  check ((direction = 'OUT') = (control_no is not null)),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id)
);
create unique index raw_file_taken_once on raw_file (partner_id, direction, sha256) where state <> 'DUPLICATE_FILE';
create unique index raw_file_offered_once on raw_file (partner_id, partner_file_id, sha256);
create index raw_file_by_time on raw_file (tenant_id, id desc);
create index raw_file_open on raw_file (tenant_id, state, id) where state in ('RECEIVED', 'PROCESSING', 'QUARANTINED', 'PREPARED', 'UNKNOWN');
create index raw_file_first on raw_file (duplicate_of) where duplicate_of is not null;

create table raw_chunk (
  raw_file_id uuid not null,
  no integer not null check (no >= 0),
  tenant_id uuid not null,
  data bytea not null,
  primary key (raw_file_id, no)
);
alter table raw_chunk alter column data set storage external;

create table raw_arrival (
  raw_file_id uuid primary key,
  tenant_id uuid not null,
  started_at timestamptz not null default now()
);
create index raw_arrival_by_time on raw_arrival (tenant_id, started_at);

create table interchange (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  partner_id uuid not null,
  raw_file_id uuid not null,
  direction text not null check (direction in ('IN', 'OUT')),
  sender_id text not null check (length(sender_id) <= 15),
  receiver_id text not null check (length(receiver_id) <= 15),
  control_no integer not null check (control_no between 0 and 999999999),
  interchange_date date not null,
  accepted boolean not null,
  number_waived boolean not null default false,
  ta1_code text,
  unique (tenant_id, id),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id),
  foreign key (tenant_id, raw_file_id) references raw_file (tenant_id, id)
);
create unique index interchange_number_once
  on interchange (partner_id, direction, sender_id, receiver_id, control_no, interchange_date) where not number_waived;
create index interchange_of_file on interchange (raw_file_id);
create index interchange_sent on interchange (partner_id, control_no, id desc) where direction = 'OUT';

create table transaction_set (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  interchange_id uuid not null,
  group_control integer not null,
  set_control text not null check (length(set_control) <= 9),
  type text not null check (length(type) <= 3),
  state text not null check (state in ('ACCEPTED', 'REJECTED', 'WRITTEN')),
  issues jsonb not null default '[]',
  unique (tenant_id, id),
  foreign key (tenant_id, interchange_id) references interchange (tenant_id, id)
);
create index transaction_set_of_interchange on transaction_set (interchange_id, group_control, set_control);
create index transaction_set_sent on transaction_set (tenant_id, group_control, set_control) where state = 'WRITTEN';

create table ack_result (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  raw_file_id uuid not null,
  kind text not null check (kind in ('TA1', '999', '277CA')),
  about_control_no integer not null,
  about_set_control text,
  about_interchange_id uuid,
  about_transaction_id uuid,
  code text not null check (length(code) <= 3),
  issues jsonb not null default '[]',
  foreign key (tenant_id, raw_file_id) references raw_file (tenant_id, id),
  foreign key (tenant_id, about_interchange_id) references interchange (tenant_id, id),
  foreign key (tenant_id, about_transaction_id) references transaction_set (tenant_id, id)
);
create index ack_result_of_file on ack_result (raw_file_id);
create index ack_result_about_interchange on ack_result (about_interchange_id) where about_interchange_id is not null;
create index ack_result_about_transaction on ack_result (about_transaction_id) where about_transaction_id is not null;

select platform.enable_tenant_rls('raw_file', false);
select platform.enable_tenant_rls('raw_chunk', false);
select platform.enable_tenant_rls('raw_arrival', false);
select platform.enable_tenant_rls('interchange', false);
select platform.enable_tenant_rls('transaction_set', false);
select platform.enable_tenant_rls('ack_result', false);

grant select, insert, update on raw_file to edi_app;
grant select, insert, delete on raw_chunk, raw_arrival to edi_app;
grant select, insert on interchange, transaction_set, ack_result to edi_app;
