alter table fee_schedule
  alter column payer_id drop not null,
  add column practice_id uuid,
  add foreign key (tenant_id, practice_id) references practice (tenant_id, id),
  add constraint fee_schedule_of_a_payer_or_a_practice
    check (case when payer_id is null then practice_id is not null and name = 'CHARGEMASTER' else practice_id is null end),
  add constraint fee_schedule_price_list_version unique (tenant_id, practice_id, name, version);

create policy practice on fee_schedule as restrictive
  using (
    practice_id is null
    or (select current_setting('app.practice_scope', true) = '*')
    or practice_id = any ((select string_to_array(nullif(current_setting('app.practice_scope', true), '*'), ',')::uuid[])::uuid[]));

alter table prior_auth_line add unique (tenant_id, practice_id, id);

create table encounter (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  patient_id uuid not null,
  provider_id uuid not null,
  service_date date not null,
  place_of_service text not null check (place_of_service ~ '^[A-Z0-9]{2}$'),
  coverage_id uuid,
  self_pay boolean not null default false,
  state text not null default 'OPEN' check (state in ('OPEN', 'FINALIZED', 'VOIDED')),
  parent_encounter_id uuid,
  external_ref text check (length(external_ref) between 1 and 60),
  finalized_at timestamptz,
  void_reason text check (length(void_reason) between 1 and 200),
  void_requested_by uuid,
  void_approved_by uuid,
  voided_at timestamptz,
  version integer not null default 0,
  created_at timestamptz not null default now(),
  created_by uuid,
  unique (tenant_id, practice_id, id),
  unique (practice_id, external_ref),
  foreign key (tenant_id, practice_id, patient_id) references patient (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, provider_id) references provider (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, coverage_id) references coverage (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, parent_encounter_id) references encounter (tenant_id, practice_id, id),
  constraint encounter_final check ((state = 'OPEN') = (finalized_at is null)),
  constraint encounter_payer check (state = 'OPEN' or self_pay = (coverage_id is null)),
  constraint encounter_void check (
    (state = 'VOIDED') = (voided_at is not null)
    and (void_requested_by is null) = (void_reason is null)
    and (state <> 'VOIDED' or void_requested_by is not null)
    and (void_requested_by is null or state <> 'OPEN')
    and (void_approved_by is null or state = 'VOIDED')),
  constraint encounter_void_needs_another_person check (void_approved_by <> void_requested_by)
);

create index encounter_by_day on encounter (practice_id, service_date, id);
create index encounter_by_state on encounter (practice_id, state, service_date, id);
create index encounter_made_final on encounter (practice_id, finalized_at) where state = 'FINALIZED';
create index encounter_void_asked on encounter (practice_id, service_date, id)
  where state = 'FINALIZED' and void_requested_by is not null;
create index encounter_coverage on encounter (coverage_id) where coverage_id is not null;
create index encounter_of_patient on encounter (patient_id, id desc);
create index encounter_of_provider on encounter (provider_id, service_date);
create index encounter_parent on encounter (parent_encounter_id) where parent_encounter_id is not null;

create table encounter_diagnosis (
  encounter_id uuid not null,
  tenant_id uuid not null,
  practice_id uuid not null,
  position smallint not null check (position between 1 and 12),
  code text collate "C" not null check (length(code) between 1 and 20),
  primary key (encounter_id, position),
  unique (encounter_id, code),
  foreign key (tenant_id, practice_id, encounter_id) references encounter (tenant_id, practice_id, id)
);

create table charge_line (
  id uuid primary key default uuidv7(),
  tenant_id uuid not null,
  practice_id uuid not null,
  encounter_id uuid not null,
  line_no smallint not null check (line_no between 1 and 50),
  code text collate "C" not null check (length(code) between 1 and 20),
  modifiers varchar(2)[] not null default '{}' check (cardinality(modifiers) <= 4),
  units integer not null check (units between 1 and 9999),
  charge_cents bigint not null check (charge_cents between 0 and 9999999999),
  pointers smallint[] not null default '{}'
    check (cardinality(pointers) <= 4 and 1 <= all (pointers) and 12 >= all (pointers)),
  prior_auth_line_id uuid,
  listed_cents bigint check (listed_cents >= 0),
  unique (encounter_id, line_no),
  unique (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, encounter_id) references encounter (tenant_id, practice_id, id),
  foreign key (tenant_id, practice_id, prior_auth_line_id) references prior_auth_line (tenant_id, practice_id, id)
);

create index charge_line_prior_auth on charge_line (prior_auth_line_id) where prior_auth_line_id is not null;

create function part_of_an_open_encounter() returns trigger language plpgsql as $$
declare
  kept text;
begin
  if tg_op <> 'INSERT' then
    select state into kept from encounter where id = old.encounter_id for share;
    if kept <> 'OPEN' then
      raise exception 'the encounter is final' using errcode = 'restrict_violation';
    end if;
  end if;
  if tg_op <> 'DELETE' then
    select state into kept from encounter where id = new.encounter_id for share;
    if kept <> 'OPEN' then
      raise exception 'the encounter is final' using errcode = 'restrict_violation';
    end if;
  end if;
  return coalesce(new, old);
end
$$;

create function encounter_goes_forward() returns trigger language plpgsql as $$
declare
  zone text;
begin
  if old.state = 'OPEN' then
    if new.state = 'VOIDED' then
      raise exception 'an open encounter cannot be voided' using errcode = 'restrict_violation';
    end if;
    if new.finalized_at > now() + interval '5 minutes' then
      raise exception 'an encounter cannot be final in the future' using errcode = 'restrict_violation';
    end if;
    return new;
  end if;
  if old.state = 'VOIDED' or new.state = 'OPEN'
      or (to_jsonb(new) - '{state,void_reason,void_requested_by,void_approved_by,voided_at,version}'::text[])
         is distinct from
         (to_jsonb(old) - '{state,void_reason,void_requested_by,void_approved_by,voided_at,version}'::text[]) then
    raise exception 'the encounter is final' using errcode = 'restrict_violation';
  end if;
  if new.state = 'VOIDED' then
    new.voided_at := now();
  end if;
  if new.state = 'VOIDED' and new.void_approved_by is null then
    select time_zone into strict zone from practice where id = new.practice_id;
    if (new.voided_at at time zone zone)::date <> (old.finalized_at at time zone zone)::date then
      raise exception 'a void after the day needs a second person' using errcode = 'restrict_violation';
    end if;
  end if;
  return new;
end
$$;

create trigger encounter_diagnosis_is_open before insert or update or delete on encounter_diagnosis
  for each row execute function part_of_an_open_encounter();
create trigger charge_line_is_open before insert or update or delete on charge_line
  for each row execute function part_of_an_open_encounter();
create trigger encounter_only_forward before update on encounter
  for each row execute function encounter_goes_forward();

select platform.enable_tenant_rls('encounter', true);
select platform.enable_tenant_rls('encounter_diagnosis', true);
select platform.enable_tenant_rls('charge_line', true);

grant select, insert, update on encounter to billing_app;
grant select, insert, update, delete on encounter_diagnosis, charge_line to billing_app;
