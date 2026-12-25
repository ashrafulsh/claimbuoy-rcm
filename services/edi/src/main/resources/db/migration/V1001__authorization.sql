alter table inquiry
  add column round integer not null default 0 check (round >= 0),
  drop constraint inquiry_tenant_id_trace_no_key,
  drop constraint inquiry_tenant_id_kind_correlation_id_key,
  add unique (tenant_id, trace_no, round),
  add unique (tenant_id, kind, correlation_id, round);

alter table raw_file drop constraint raw_file_check2;
alter table raw_file add constraint raw_file_number_of_ours check (direction = 'OUT' or control_no is null);
