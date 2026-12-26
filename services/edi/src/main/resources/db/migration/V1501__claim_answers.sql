alter table ack_result
  alter column about_control_no drop not null,
  alter column code drop not null,
  add column outbound_batch_id uuid,
  add column submission_id uuid,
  add column claim_position integer,
  add column pcn varchar(50) collate "C" check (pcn <> ''),
  add column pccn varchar(50) check (pccn <> ''),
  add column category varchar(30),
  add column status varchar(30),
  add column match_state text check (match_state in ('MATCHED', 'UNMATCHED', 'OTHER_PAYER')),
  add constraint ack_result_about check (
    case when kind = '277CA' then pcn is not null and match_state is not null
      else about_control_no is not null and code is not null end);

create unique index ack_result_claim_once on ack_result (raw_file_id, pcn) where kind = '277CA';
create index outbound_claim_by_pcn on outbound_claim (tenant_id, pcn);
