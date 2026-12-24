begin;

create temporary table person (
  username text, subject uuid, name text, tenant uuid, roles text, practices text
) on commit drop;

\copy person from stdin with (format csv, header)
\.

insert into tenant_registry (id, name) values
  ('01941f29-7c00-7000-8000-00000000000a', 'Zephyrine Billing Cooperative (DEMO)'),
  ('01941f29-7c00-7000-8000-00000000000b', 'Obsidian Quay Medical Group (DEMO)')
on conflict do nothing;

create temporary table office (tenant uuid, code text, name text, npi text, zone text) on commit drop;
insert into office values
  ('01941f29-7c00-7000-8000-00000000000a', 'QFP', 'Quillfeather Family Practice', '9000000015', 'America/Chicago'),
  ('01941f29-7c00-7000-8000-00000000000a', 'MGO', 'Marrowgate Orthopaedics', '9000000023', 'America/New_York'),
  ('01941f29-7c00-7000-8000-00000000000a', 'LFP', 'Lanternfish Paediatrics', '9000000031', 'America/Los_Angeles'),
  ('01941f29-7c00-7000-8000-00000000000b', 'OQM', 'Obsidian Quay Medical Group', '9000000049', 'America/Denver');

do $$
declare
  here uuid;
begin
  perform set_config('app.practice_scope', '*', true);
  for here in select distinct tenant from office loop
    perform set_config('app.tenant_id', here::text, true);
    insert into practice (tenant_id, code, name, npi, time_zone)
      select tenant, code, name, npi, zone from office where tenant = here
      on conflict do nothing;
    with added as (
      insert into app_user (tenant_id, subject, username, display_name, email, all_practices)
        select tenant, subject, username, name, username || '@example.test', practices = '*'
          from person where tenant = here
        on conflict do nothing
        returning id, username
    ), named as (
      insert into user_role (user_id, tenant_id, role)
        select added.id, here, role
          from added join person using (username), string_to_table(person.roles, ' ') role
        returning user_id
    )
    insert into user_practice (user_id, practice_id, tenant_id)
      select distinct added.id, practice.id, here
        from added join person using (username)
        join practice on practice.code = any (string_to_array(person.practices, ' '))
       where practice.tenant_id = here;
    insert into outbox (id, tenant_id, channel, destination, msg_key, type, payload, created_at)
      select id, here, 'KAFKA', 'cb.billing.reference.v1', here || ':' || entity, type,
             jsonb_strip_nulls(jsonb_build_object(
               'eventId', id, 'eventType', type, 'schemaVersion', 1, 'tenantId', here, 'practiceId', practice,
               'occurredAt', to_char(now() at time zone 'utc', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'), 'payload', state)),
             now()
        from (
          select gen_random_uuid(), here, 'TenantChanged', null::uuid, jsonb_build_object('status', status, 'version', 0)
            from tenant_registry where tenant_registry.id = here
          union all
          select gen_random_uuid(), practice.id, 'PracticeChanged', practice.id,
                 jsonb_build_object('practiceId', practice.id, 'code', code, 'name', name, 'npi', npi,
                                    'timeZone', time_zone, 'version', version)
            from practice where tenant_id = here
        ) event (id, entity, type, practice, state);
  end loop;
end
$$;

commit;
