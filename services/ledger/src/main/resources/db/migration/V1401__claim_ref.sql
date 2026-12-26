create table claim_ref (
  claim_id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  payer_id uuid not null,
  encounter_id uuid not null,
  patient_id uuid not null,
  order_no smallint not null check (order_no >= 1),
  unique (tenant_id, practice_id, claim_id)
);

create index claim_ref_encounter on claim_ref (tenant_id, encounter_id, order_no);

create table claim_line_ref (
  claim_line_id uuid primary key,
  tenant_id uuid not null,
  practice_id uuid not null,
  claim_id uuid not null,
  charge_line_id uuid not null,
  line_no smallint not null check (line_no >= 1),
  code varchar(20) not null,
  charge_cents bigint not null check (charge_cents >= 0),
  expected_cents bigint check (expected_cents >= 0),
  foreign key (tenant_id, practice_id, claim_id) references claim_ref (tenant_id, practice_id, claim_id),
  unique (claim_id, line_no)
);

create index claim_line_ref_charge on claim_line_ref (tenant_id, charge_line_id);

create table claim_pcn_ref (
  tenant_id uuid not null,
  pcn varchar(20) collate "C" not null,
  practice_id uuid not null,
  claim_id uuid not null,
  seq smallint not null check (seq >= 1),
  frequency char(1) not null check (frequency in ('1', '7', '8')),
  primary key (tenant_id, pcn),
  foreign key (tenant_id, practice_id, claim_id) references claim_ref (tenant_id, practice_id, claim_id),
  unique (claim_id, seq)
);

select platform.enable_tenant_rls('claim_ref', true);
select platform.enable_tenant_rls('claim_line_ref', true);
select platform.enable_tenant_rls('claim_pcn_ref', true);

grant select, insert on claim_ref, claim_line_ref, claim_pcn_ref to ledger_app;
