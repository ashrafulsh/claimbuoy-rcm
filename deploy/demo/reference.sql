begin;

create temporary table demo_payer (
  electronic_id text, name text, kind text, indicator text, attachments boolean,
  filing_unit text, filing_value integer, basis text, policy text, corrected_days integer,
  route text, urgent_hours integer, standard_days integer, levels jsonb, presumed integer, overpayment integer, omits boolean
) on commit drop;
insert into demo_payer values
  ('ZZPAY01', 'Zorblatt Mutual (DEMO)', 'COMMERCIAL', 'ZC', true, 'DAY', 90, 'PRIMARY_REMIT_DATE', 'FREQ_7_8', 180,
   'FHIR', null, null, '[{"days": 180, "basis": "SENT"}]', 0, null, false),
  ('ZZPAY02', 'Federal Elder Plan (DEMO)', 'GOVERNMENT', 'ZG', true, 'YEAR', 1, 'SERVICE_DATE', 'NEW_CLAIM_ONLY', 365,
   'X12_278', 72, 7, '[{"days": 120, "basis": "RECEIVED"}, {"days": 180, "basis": "RECEIVED"}]', 5, 60, false),
  ('ZZPAY03', 'Quibble Health HMO (DEMO)', 'COMMERCIAL', 'ZH', false, 'DAY', 180, 'PRIMARY_REMIT_DATE', 'FREQ_7_8', 180,
   'X12_278', 72, 7, '[{"days": 60, "basis": "SENT"}]', 0, null, false),
  ('ZZPAY04', 'State Aid Programme (DEMO)', 'GOVERNMENT', 'ZA', false, 'DAY', 180, 'PRIMARY_REMIT_DATE', 'FREQ_7_8', 180,
   'NONE', null, null, '[{"days": 90, "basis": "SENT"}]', 0, 60, true);

create temporary table demo_provider (office text, npi text, first_name text, last_name text) on commit drop;
insert into demo_provider values
  ('QFP', '9000000056', 'Ottoline', 'Brackwater'),
  ('QFP', '9000000064', 'Thaddeus', 'Plimsoll'),
  ('QFP', '9000000072', 'Marguerite', 'Osterhaven'),
  ('QFP', '9000000080', 'Ignatius', 'Wexcombe'),
  ('MGO', '9000000098', 'Seraphina', 'Holloway-Reyes'),
  ('MGO', '9000000106', 'Barnaby', 'Thistlewood'),
  ('MGO', '9000000114', 'Anneliese', 'Drummond-Okafor'),
  ('LFP', '9000000122', 'Percival', 'Nightingale'),
  ('LFP', '9000000130', 'Rosamund', 'Vantongeren'),
  ('LFP', '9000000148', 'Leopold', 'Achebe'),
  ('OQM', '9000000155', 'Clementine', 'Farquhar'),
  ('OQM', '9000000163', 'Desmond', 'Ravenscroft');

create temporary table demo_role (group_code text, reason text, role text) on commit drop;
insert into demo_role values
  ('PROVIDER', 'ZZ001', 'CONTRACTUAL'), ('PATIENT', 'ZZ002', 'PATIENT_DEDUCTIBLE'),
  ('PATIENT', 'ZZ003', 'PATIENT_COINSURANCE'), ('PATIENT', 'ZZ004', 'PATIENT_COPAY'),
  ('PROVIDER', 'ZZ010', 'DENIAL'), ('PROVIDER', 'ZZ011', 'DENIAL'), ('PROVIDER', 'ZZ012', 'DENIAL'),
  ('PROVIDER', 'ZZ013', 'DENIAL'), ('PROVIDER', 'ZZ014', 'DENIAL'), ('PROVIDER', 'ZZ015', 'DENIAL'),
  ('PATIENT', 'ZZ015', 'PATIENT_NONCOVERED'), ('PATIENT', 'ZZ016', 'DENIAL'),
  ('OTHER_PAYER', 'ZZ020', 'PRIOR_PAYER'), ('PROVIDER', 'ZZ021', 'SEQUESTRATION');

create temporary table demo_set (kind text, name text) on commit drop;
insert into demo_set values
  ('PROCEDURE', 'Demo procedures'), ('MODIFIER', 'Demo modifiers'), ('DIAGNOSIS', 'Demo diagnoses'),
  ('ADJUSTMENT_REASON', 'Demo reasons of adjustments'), ('REMARK', 'Demo remarks'),
  ('CLAIM_STATUS_CATEGORY', 'Demo groups of claim states'), ('CLAIM_STATUS', 'Demo claim states'),
  ('SERVICE_TYPE', 'Demo service types'), ('PLACE_OF_SERVICE', 'Demo places of service'),
  ('AUTH_REASON', 'Demo reasons of authorizations'), ('PAIR_EDIT', 'Demo pairs'), ('UNIT_EDIT', 'Demo units');

create temporary table demo_code (kind text, code text, description text) on commit drop;
insert into demo_code values
  ('PROCEDURE', 'ZZ101', 'Demo visit, short'), ('PROCEDURE', 'ZZ102', 'Demo visit, long'),
  ('PROCEDURE', 'ZZ103', 'Demo visit, first of a new patient'), ('PROCEDURE', 'ZZ104', 'Demo visit, yearly check'),
  ('PROCEDURE', 'ZZ201', 'Demo injection'), ('PROCEDURE', 'ZZ202', 'Demo blood draw'),
  ('PROCEDURE', 'ZZ203', 'Demo wound care'), ('PROCEDURE', 'ZZ204', 'Demo joint support'),
  ('PROCEDURE', 'ZZ301', 'Demo scan'), ('PROCEDURE', 'ZZ302', 'Demo scan, two views'),
  ('PROCEDURE', 'ZZ303', 'Demo hearing test'), ('PROCEDURE', 'ZZ401', 'Demo exercise lesson'),
  ('MODIFIER', 'Z1', 'Demo separate service'), ('MODIFIER', 'Z2', 'Demo second procedure'),
  ('DIAGNOSIS', 'ZZD01', 'Demo sore elbow'), ('DIAGNOSIS', 'ZZD02', 'Demo stiff knee'),
  ('DIAGNOSIS', 'ZZD03', 'Demo long cough'), ('DIAGNOSIS', 'ZZD04', 'Demo sleepless nights'),
  ('DIAGNOSIS', 'ZZD05', 'Demo itchy skin'), ('DIAGNOSIS', 'ZZD06', 'Demo check without complaint'),
  ('ADJUSTMENT_REASON', 'ZZ001', 'Demo contract price'), ('ADJUSTMENT_REASON', 'ZZ002', 'Demo deductible'),
  ('ADJUSTMENT_REASON', 'ZZ003', 'Demo coinsurance'), ('ADJUSTMENT_REASON', 'ZZ004', 'Demo copay'),
  ('ADJUSTMENT_REASON', 'ZZ010', 'Demo no authorization'), ('ADJUSTMENT_REASON', 'ZZ011', 'Demo late filing'),
  ('ADJUSTMENT_REASON', 'ZZ012', 'Demo duplicate'), ('ADJUSTMENT_REASON', 'ZZ013', 'Demo part of another service'),
  ('ADJUSTMENT_REASON', 'ZZ014', 'Demo coverage ended'), ('ADJUSTMENT_REASON', 'ZZ015', 'Demo not covered'),
  ('ADJUSTMENT_REASON', 'ZZ016', 'Demo denied, patient may be billed'),
  ('ADJUSTMENT_REASON', 'ZZ020', 'Demo paid by the first payer'),
  ('ADJUSTMENT_REASON', 'ZZ021', 'Demo government reduction'),
  ('REMARK', 'ZZN01', 'Demo papers are missing'), ('REMARK', 'ZZN02', 'Demo appeal is possible'),
  ('CLAIM_STATUS_CATEGORY', 'ZZA1', 'Demo received'), ('CLAIM_STATUS_CATEGORY', 'ZZA2', 'Demo accepted'),
  ('CLAIM_STATUS_CATEGORY', 'ZZA3', 'Demo rejected'), ('CLAIM_STATUS_CATEGORY', 'ZZF1', 'Demo paid'),
  ('CLAIM_STATUS_CATEGORY', 'ZZP1', 'Demo pending'),
  ('CLAIM_STATUS', 'ZZS01', 'Demo member not found'), ('CLAIM_STATUS', 'ZZS02', 'Demo waits for review'),
  ('SERVICE_TYPE', 'ZA', 'Demo office care'), ('SERVICE_TYPE', 'ZB', 'Demo pictures'),
  ('PLACE_OF_SERVICE', 'Z1', 'Demo office'), ('PLACE_OF_SERVICE', 'Z2', 'Demo clinic'),
  ('AUTH_REASON', 'ZZR01', 'Demo not needed for this care'), ('AUTH_REASON', 'ZZR02', 'Demo papers are missing');

do $$
declare
  here uuid;
  first_day constant date := '2024-01-01';
begin
  perform set_config('app.practice_scope', '*', true);
  for here in values ('01941f29-7c00-7000-8000-00000000000a'::uuid), ('01941f29-7c00-7000-8000-00000000000b') loop
    perform set_config('app.tenant_id', here::text, true);

    insert into provider (tenant_id, practice_id, npi, first_name, last_name)
      select here, practice.id, demo.npi, first_name, last_name
        from demo_provider demo join practice on practice.code = demo.office
      on conflict do nothing;

    with added as (
      insert into payer (tenant_id, electronic_id, name, kind, claim_filing_indicator, supports_attachments)
        select here, electronic_id, name, kind, indicator, attachments from demo_payer
        on conflict do nothing
        returning id, electronic_id
    )
    insert into payer_rule
      (tenant_id, payer_id, effective, filing_unit, filing_value, secondary_filing_basis, corrected_claim_policy,
       corrected_filing_days, prior_auth_route, auth_required_masks, auth_urgent_hours, auth_standard_days,
       appeal_levels, notice_presumed_days, overpayment_days, omits_pr_in_reversal)
      select here, added.id, daterange(first_day, null), filing_unit, filing_value, basis, policy,
             corrected_days, route, case when route = 'NONE' then '{}'::text[] else '{ZZ3*}' end, urgent_hours,
             standard_days, levels, presumed, overpayment, omits
        from added join demo_payer using (electronic_id);

    insert into adjustment_role_map (tenant_id, group_code, reason_code, role)
      select here, group_code, reason, role from demo_role
      on conflict do nothing;

    with added as (
      insert into code_set
        (tenant_id, kind, name, version, effective, source, licence_attested_by, licence_attested_at, status, row_count)
        select here, kind, name, 'demo-1', daterange(first_day, null), 'Invented for this demo', 'Demo data', now(), 'ACTIVE',
               case kind when 'PAIR_EDIT' then 1 when 'UNIT_EDIT' then 2
                         else (select count(*) from demo_code where demo_code.kind = demo_set.kind) end
          from demo_set
         where not exists (select 1 from code_set known where known.kind = demo_set.kind)
        returning id, kind
    ), codes as (
      insert into code_entry (tenant_id, code_set_id, code, description, effective)
        select here, added.id, code, description, daterange(first_day, null) from added join demo_code using (kind)
    ), pairs as (
      insert into code_pair_edit (tenant_id, code_set_id, column_one, column_two, modifier_allowed, effective)
        select here, id, 'ZZ102', 'ZZ201', true, daterange(first_day, null) from added where kind = 'PAIR_EDIT'
    )
    insert into code_unit_edit (tenant_id, code_set_id, code, max_units, basis)
      select here, id, code, most, basis
        from added cross join (values ('ZZ201', 4, 'DAY'), ('ZZ301', 2, 'LINE')) edit (code, most, basis)
       where kind = 'UNIT_EDIT';

    update code_entry set attributes = jsonb_build_object('role', demo.role)
      from code_set, (values ('ZZA1', 'ACCEPTED'), ('ZZA2', 'ACCEPTED'), ('ZZA3', 'REJECTED'),
                             ('ZZP1', 'PENDING'), ('ZZF1', 'FINALIZED')) demo (code, role)
     where code_set.id = code_entry.code_set_id and code_set.kind = 'CLAIM_STATUS_CATEGORY'
       and code_set.version = 'demo-1' and code_entry.code = demo.code and code_entry.attributes is null;

    insert into outbox (id, tenant_id, channel, destination, msg_key, type, payload, created_at)
      select id, here, 'KAFKA', 'cb.billing.reference.v1', here || ':' || entity, type,
             jsonb_strip_nulls(jsonb_build_object(
               'eventId', id, 'eventType', type, 'schemaVersion', 1, 'tenantId', here,
               'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'), 'payload', state)),
             now()
        from (
          select gen_random_uuid(), payer.id, 'PayerChanged',
                 jsonb_build_object('payerId', payer.id, 'electronicId', electronic_id, 'name', name, 'kind', kind,
                   'status', status, 'version', version, 'rules', coalesce((
                     select jsonb_agg(jsonb_build_object(
                              'ruleId', rule.id, 'firstDay', lower(effective), 'lastDay', upper(effective) - 1,
                              'overpaymentDays', overpayment_days, 'omitsPatientShareInReversal', omits_pr_in_reversal))
                       from payer_rule rule where rule.payer_id = payer.id), '[]'))
            from payer
          union all
          select gen_random_uuid(), id, 'RoleMapChanged',
                 jsonb_build_object('mappingId', id, 'payerId', payer_id, 'group', group_code, 'reasonCode', reason_code,
                   'role', role, 'version', version)
            from adjustment_role_map
        ) event (id, entity, type, state);
  end loop;
end
$$;

commit;
