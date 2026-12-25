begin;

create temporary table demo_fee (payer text, code text, modifier text, cents bigint) on commit drop;
insert into demo_fee values
  ('ZZPAY01', 'ZZ101', '', 10000), ('ZZPAY01', 'ZZ101', 'Z1', 8500), ('ZZPAY01', 'ZZ102', '', 14533),
  ('ZZPAY01', 'ZZ103', '', 18000), ('ZZPAY01', 'ZZ104', '', 16500), ('ZZPAY01', 'ZZ201', '', 9000),
  ('ZZPAY01', 'ZZ202', '', 1250), ('ZZPAY01', 'ZZ203', '', 11275), ('ZZPAY01', 'ZZ204', '', 6400),
  ('ZZPAY01', 'ZZ301', '', 21000), ('ZZPAY01', 'ZZ302', '', 26500), ('ZZPAY01', 'ZZ303', '', 7800),
  ('ZZPAY02', 'ZZ101', '', 8210), ('ZZPAY02', 'ZZ102', '', 11987), ('ZZPAY02', 'ZZ103', '', 14640),
  ('ZZPAY02', 'ZZ104', '', 13305), ('ZZPAY02', 'ZZ201', '', 7015), ('ZZPAY02', 'ZZ202', '', 985),
  ('ZZPAY02', 'ZZ203', '', 9120), ('ZZPAY02', 'ZZ301', '', 17450), ('ZZPAY02', 'ZZ302', '', 21730),
  ('ZZPAY03', 'ZZ101', '', 9100), ('ZZPAY03', 'ZZ102', '', 13400), ('ZZPAY03', 'ZZ201', '', 7700),
  ('ZZPAY03', 'ZZ301', '', 19900), ('ZZPAY03', 'ZZ302', '', 24100);

create temporary table demo_contract (
  practice text, payer text, version integer, effective daterange, status text, percents numeric[]
) on commit drop;
insert into demo_contract values
  ('QFP', 'ZZPAY01', 1, '[2024-01-01,2026-01-01)', 'ACTIVE', '{100,50}'),
  ('QFP', 'ZZPAY01', 2, '[2026-01-01,)', 'ACTIVE', '{100,50}'),
  ('QFP', 'ZZPAY02', 1, '[2024-01-01,)', 'ACTIVE', '{100,50}'),
  ('MGO', 'ZZPAY01', 1, '[2024-01-01,)', 'ACTIVE', '{100,50,25}'),
  ('MGO', 'ZZPAY03', 1, '[2025-01-01,)', 'ACTIVE', '{100,50}'),
  ('LFP', 'ZZPAY01', 1, '[2024-01-01,)', 'ACTIVE', '{100}'),
  ('LFP', 'ZZPAY03', 1, '[2024-01-01,)', 'ACTIVE', '{100,50}'),
  ('LFP', 'ZZPAY03', 2, '[2027-01-01,)', 'DRAFT', '{100,50}');

create temporary table demo_term (
  practice text, payer text, version integer, priority integer, codes jsonb, method text, percent numeric,
  cents bigint, lesser boolean, together text
) on commit drop;
insert into demo_term values
  ('QFP', 'ZZPAY01', 1, 10, '["*"]', 'FEE_SCHEDULE', 100, null, true, null),
  ('QFP', 'ZZPAY01', 2, 10, '["ZZ1*"]', 'FEE_SCHEDULE', 110, null, true, 'A'),
  ('QFP', 'ZZPAY01', 2, 20, '["ZZ2*", "ZZ3*"]', 'FEE_SCHEDULE', 100, null, true, 'A'),
  ('QFP', 'ZZPAY01', 2, 30, '["*"]', 'PERCENT_OF_CHARGE', 62.5, null, false, null),
  ('QFP', 'ZZPAY02', 1, 10, '["*"]', 'FEE_SCHEDULE', 100, null, true, 'A'),
  ('MGO', 'ZZPAY01', 1, 10, '["ZZ204"]', 'FLAT', null, 7250, false, null),
  ('MGO', 'ZZPAY01', 1, 20, '["*"]', 'FEE_SCHEDULE', 125, null, true, 'S'),
  ('MGO', 'ZZPAY03', 1, 10, '["*"]', 'FEE_SCHEDULE', 105.5, null, true, 'S'),
  ('LFP', 'ZZPAY01', 1, 10, '["*"]', 'PERCENT_OF_CHARGE', 70, null, false, null),
  ('LFP', 'ZZPAY03', 1, 10, '["*"]', 'FEE_SCHEDULE', 100, null, true, 'A'),
  ('LFP', 'ZZPAY03', 2, 10, '["*"]', 'FEE_SCHEDULE', 104, null, true, 'A');

do $$
declare
  here uuid;
begin
  perform set_config('app.practice_scope', '*', true);
  for here in values ('01941f29-7c00-7000-8000-00000000000a'::uuid), ('01941f29-7c00-7000-8000-00000000000b') loop
    perform set_config('app.tenant_id', here::text, true);
    continue when exists (select 1 from fee_schedule);

    with schedules as (
      insert into fee_schedule (tenant_id, payer_id, name, version, effective, status, row_count)
        select here, payer.id, 'Demo fees', 'demo-1', '[2024-01-01,)', 'ACTIVE', count(*)
          from payer join demo_fee on demo_fee.payer = electronic_id group by payer.id
        returning id, payer_id
    )
    insert into fee_schedule_line (tenant_id, fee_schedule_id, code, modifier, amount_cents)
      select here, schedules.id, code, modifier, cents
        from schedules join payer on payer.id = payer_id join demo_fee on demo_fee.payer = electronic_id;

    insert into contract (tenant_id, practice_id, payer_id, name, version, effective, status, mpr_percents)
      select here, practice.id, payer.id, practice.code || '-' || payer.electronic_id, demo.version, demo.effective,
             demo.status, demo.percents
        from demo_contract demo join practice on practice.code = demo.practice
             join payer on payer.electronic_id = demo.payer
       order by demo.version;

    insert into contract_term
      (tenant_id, practice_id, contract_id, priority, code_match, method, fee_schedule_id, percent, flat_cents,
       lesser_of_charge, multiple_procedure_group)
      select here, contract.practice_id, contract.id, priority, codes, method,
             case method when 'FEE_SCHEDULE' then fee_schedule.id end, percent, cents, lesser, together
        from demo_term demo join practice on practice.code = demo.practice
             join payer on payer.electronic_id = demo.payer
             join contract on contract.practice_id = practice.id and contract.payer_id = payer.id
                          and contract.version = demo.version
             left join fee_schedule on fee_schedule.payer_id = payer.id;
  end loop;
end
$$;

commit;
