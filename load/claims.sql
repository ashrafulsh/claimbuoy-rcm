with visit as materialized (
  select n, uuidv7() as entry, uuidv7() as encounter, uuidv7() as patient, uuidv7() as charge_line,
         uuidv7() as claim, uuidv7() as claim_line
    from generate_series(1, :claims) n),
accounts as (
  insert into patient_account (tenant_id, practice_id, patient_id, number, status, version)
  select :'tenant', :'practice', patient, :'prefix' || n, 'ACTIVE', 0 from visit),
entries as (
  insert into journal_entry (id, tenant_id, practice_id, kind, effective_on, source_type, source_id, line_count)
  select entry, :'tenant', :'practice', 'CHARGE', current_date, 'ENCOUNTER', encounter, 2 from visit),
lines as (
  insert into journal_line (entry_id, no, tenant_id, practice_id, account_code, amount_cents, charge_line_id,
                            encounter_id, payer_id, patient_account_id, service_date)
  select entry, side.no, :'tenant', :'practice', side.account, side.cents, charge_line, encounter,
         :'payer', patient, current_date
    from visit cross join (values (1, 1100, 15000), (2, 4000, -15000)) side (no, account, cents)),
owed as (
  insert into account_balance (tenant_id, practice_id, account_code, dim_key, charge_line_id, payer_id, service_date,
                               balance_cents)
  select :'tenant', :'practice', 1100, charge_line || ':' || :'payer', charge_line, :'payer', current_date, 15000
    from visit),
earned as (
  insert into account_balance (tenant_id, practice_id, account_code, dim_key, balance_cents)
  values (:'tenant', :'practice', 4000, :'practice', -15000 * :claims)
  on conflict (tenant_id, account_code, dim_key)
  do update set balance_cents = account_balance.balance_cents + excluded.balance_cents),
claims as (
  insert into claim_ref (claim_id, tenant_id, practice_id, payer_id, encounter_id, patient_id, order_no)
  select claim, :'tenant', :'practice', :'payer', encounter, patient, 1 from visit),
claim_lines as (
  insert into claim_line_ref (claim_line_id, tenant_id, practice_id, claim_id, charge_line_id, line_no, code,
                              charge_cents)
  select claim_line, :'tenant', :'practice', claim, charge_line, 1, 'ZZ101', 15000 from visit)
insert into claim_pcn_ref (tenant_id, pcn, practice_id, claim_id, seq, frequency)
select :'tenant', :'prefix' || lpad(n::text, 6, '0'), :'practice', claim, 1, '1' from visit;
