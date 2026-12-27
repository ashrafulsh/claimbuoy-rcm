create table remittance (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid,
  raw_file_id uuid not null,
  transaction_set_id uuid not null,
  place integer not null check (place >= 1),
  partner_id uuid not null,
  payer_id uuid,
  payer_name varchar(60) not null,
  payer_code varchar(50) not null,
  payee_name varchar(60) not null,
  payee_npi varchar(80) not null,
  trace_no varchar(50) collate "C" not null check (trace_no <> ''),
  payment_date date not null,
  method varchar(3) not null,
  total_cents bigint not null,
  claims_cents bigint not null default 0,
  provider_adj_cents bigint not null default 0,
  claim_count integer not null default 0 check (claim_count >= 0),
  held_count integer not null default 0 check (held_count between 0 and claim_count),
  state text not null default 'READING'
    check (state in ('READING', 'CHECKED', 'HELD', 'DUPLICATE_SUSPECT', 'RELEASED', 'DISCARDED')),
  reason varchar(40) check (reason <> ''),
  twin_id uuid,
  release_position integer not null default 0 check (release_position >= 0),
  received_at timestamptz not null,
  state_at timestamptz not null,
  unique (tenant_id, id),
  unique (raw_file_id, place),
  foreign key (tenant_id, raw_file_id) references raw_file (tenant_id, id),
  foreign key (tenant_id, transaction_set_id) references transaction_set (tenant_id, id),
  foreign key (tenant_id, partner_id) references partner (tenant_id, id),
  foreign key (tenant_id, twin_id) references remittance (tenant_id, id),
  constraint remittance_has_an_owner
    check (state in ('READING', 'HELD', 'DISCARDED') or practice_id is not null and payer_id is not null),
  constraint remittance_held_for_a_reason check (state <> 'HELD' or reason is not null),
  constraint remittance_has_a_twin check (state <> 'DUPLICATE_SUSPECT' or twin_id is not null)
);

create index remittance_list on remittance (tenant_id, id desc);
create index remittance_by_trace on remittance (tenant_id, trace_no, payee_npi);
create index remittance_waiting on remittance (tenant_id, state_at)
  where state in ('HELD', 'DUPLICATE_SUSPECT');
create index remittance_of_twin on remittance (twin_id) where twin_id is not null;
create index remittance_of_set on remittance (transaction_set_id);

create table remit_claim (
  id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid,
  remittance_id uuid not null,
  position integer not null check (position >= 1),
  pcn varchar(38) collate "C" not null check (pcn <> ''),
  pccn varchar(50) collate "C" check (pccn <> ''),
  status_code varchar(2) not null,
  charge_cents bigint not null,
  paid_cents bigint not null,
  patient_resp_cents bigint not null,
  names_enc bytea,
  service_from date,
  held boolean not null,
  unique (remittance_id, position),
  foreign key (tenant_id, remittance_id) references remittance (tenant_id, id)
);

create index remit_claim_by_pcn on remit_claim (tenant_id, pcn);
create index remit_claim_by_payer_number on remit_claim (tenant_id, pccn) where pccn is not null;

create table remit_line (
  remit_claim_id uuid not null references remit_claim,
  line_no smallint not null check (line_no >= 1),
  tenant_id uuid not null,
  practice_id uuid,
  code varchar(48) not null,
  modifiers varchar(2)[] not null,
  charge_cents bigint not null,
  paid_cents bigint not null,
  units numeric,
  line_ref varchar(50) collate "C" check (line_ref <> ''),
  service_date date,
  remarks varchar(30)[] not null,
  primary key (remit_claim_id, line_no)
);

create table remit_adjustment (
  remit_claim_id uuid not null references remit_claim,
  place smallint not null check (place >= 1),
  tenant_id uuid not null,
  practice_id uuid,
  line_no smallint,
  group_code varchar(2) not null,
  reason_code varchar(5) not null,
  amount_cents bigint not null,
  quantity numeric,
  primary key (remit_claim_id, place),
  foreign key (remit_claim_id, line_no) references remit_line (remit_claim_id, line_no)
);

create table remit_provider_adjustment (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid,
  remittance_id uuid not null,
  reason varchar(2) not null,
  reference varchar(50) check (reference <> ''),
  fiscal_period_end date not null,
  amount_cents bigint not null,
  foreign key (tenant_id, remittance_id) references remittance (tenant_id, id)
);

create index remit_provider_adjustment_of_remittance on remit_provider_adjustment (remittance_id, id);

create table remit_issue (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid,
  remittance_id uuid not null,
  remit_claim_id uuid references remit_claim,
  level text not null check (level in ('LINE', 'CLAIM', 'REMITTANCE')),
  line_no smallint,
  code varchar(40) not null check (code <> ''),
  expected_cents bigint,
  found_cents bigint,
  foreign key (tenant_id, remittance_id) references remittance (tenant_id, id),
  check ((level = 'REMITTANCE') = (remit_claim_id is null)),
  check ((level = 'LINE') = (line_no is not null))
);

create index remit_issue_of_claim on remit_issue (remit_claim_id, id) where remit_claim_id is not null;
create index remit_issue_of_remittance on remit_issue (remittance_id, id) where remit_claim_id is null;

select platform.enable_tenant_rls('remittance', true);
select platform.enable_tenant_rls('remit_claim', true);
select platform.enable_tenant_rls('remit_line', true);
select platform.enable_tenant_rls('remit_adjustment', true);
select platform.enable_tenant_rls('remit_provider_adjustment', true);
select platform.enable_tenant_rls('remit_issue', true);

grant select, insert, update on remittance, remit_claim to edi_app;
grant select, insert on remit_line, remit_adjustment, remit_provider_adjustment, remit_issue to edi_app;
grant update (practice_id) on remit_line, remit_adjustment, remit_provider_adjustment, remit_issue to edi_app;
