create table outbound_batch (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  partner_id uuid,
  raw_file_id uuid unique,
  state text not null default 'BUILDING'
    check (state in ('BUILDING', 'PREPARED', 'SENDING', 'UNKNOWN', 'HELD', 'REFUSED', 'SENT', 'ABANDONED')),
  state_at timestamptz not null,
  code varchar(60) check (code <> ''),
  claim_count integer not null default 0 check (claim_count >= 0),
  attempts integer not null default 0,
  lease_token uuid,
  lease_until timestamptz,
  last_put_started_at timestamptz,
  not_received_count smallint not null default 0,
  last_answer varchar(60) check (last_answer <> ''),
  last_answer_at timestamptz,
  next_question_at timestamptz,
  arrived_late_at timestamptz,
  sent_at timestamptz,
  created_at timestamptz not null default now(),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id),
  foreign key (tenant_id, raw_file_id) references raw_file (tenant_id, id),
  constraint outbound_batch_sent check ((state = 'SENT') = (sent_at is not null)),
  constraint outbound_batch_file check (raw_file_id is not null or state in ('BUILDING', 'HELD', 'ABANDONED')),
  constraint outbound_batch_put check (raw_file_id is not null or last_put_started_at is null),
  constraint outbound_batch_partner check (raw_file_id is null or partner_id is not null)
);

create index outbound_batch_list on outbound_batch (practice_id, state, id desc);
create index outbound_batch_open on outbound_batch (tenant_id, state_at) where state in ('BUILDING', 'PREPARED', 'SENDING');
create index outbound_batch_question on outbound_batch (tenant_id, next_question_at) where next_question_at is not null;
create index outbound_batch_of_partner on outbound_batch (partner_id);

create table outbound_claim (
  submission_id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  outbound_batch_id uuid not null,
  claim_id uuid not null,
  pcn varchar(20) collate "C" not null check (pcn <> ''),
  seq smallint not null check (seq >= 1),
  frequency char(1) not null check (frequency in ('1', '7', '8')),
  position integer not null check (position >= 1),
  foreign key (tenant_id, practice_id, outbound_batch_id) references outbound_batch (tenant_id, practice_id, id)
);

create index outbound_claim_of_batch on outbound_claim (outbound_batch_id, position);

alter table raw_file drop constraint raw_file_reason_check;
alter table raw_file add constraint raw_file_reason_check
  check (reason in ('CONTROL_NUMBER_REUSED', 'UNREADABLE', 'WRONG_PARTNER', 'TOO_LARGE', 'TOO_MANY_PARTS',
    'PROCESSING_FAILED', 'REFUSED_BY_PARTNER', 'WITHDRAWN'));

select platform.enable_tenant_rls('outbound_batch', true);
select platform.enable_tenant_rls('outbound_claim', true);

grant select, insert, update on outbound_batch to edi_app;
grant select, insert, update, delete on outbound_claim to edi_app;
