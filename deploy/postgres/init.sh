#!/usr/bin/env bash
set -euo pipefail

run() {
  psql --no-psqlrc --set ON_ERROR_STOP=1 --username postgres --dbname "$@"
}

create_role() {
  run postgres --set role="$1" --set secret="/run/secrets/postgres_$1" <<'SQL'
\set password `cat :secret`
create role :"role" login password :'password' nosuperuser nocreatedb nocreaterole nobypassrls noreplication;
SQL
}

create_database() {
  run postgres --set name="$1" --set owner="$2" <<'SQL'
create database :"name" owner :"owner";
revoke all on database :"name" from public;
\connect :"name"
revoke all on schema public from public;
grant all on schema public to :"owner";
SQL
}

allow_to_connect() {
  run "$1" --set name="$1" --set role="$2" <<'SQL'
grant connect on database :"name" to :"role";
grant usage on schema public to :"role";
alter role :"role" set idle_in_transaction_session_timeout = '60s';
alter role :"role" set transaction_timeout = '15min';
alter role :"role" set lock_timeout = '3s';
SQL
}

let_support_read() {
  run "$1" --set owner="$1_owner" --set support="$1_support" <<'SQL'
alter default privileges for role :"owner" in schema public grant select on tables to :"support";
alter role :"support" set default_transaction_read_only = on;
SQL
}

create_role keycloak
create_database keycloak keycloak

create_role payersim_owner
create_database payersim payersim_owner
create_role payersim_app
allow_to_connect payersim payersim_app

for service in billing edi ledger insight; do
  create_role "${service}_owner"
  create_database "$service" "${service}_owner"
  for login in app relay support; do
    create_role "${service}_$login"
    allow_to_connect "$service" "${service}_$login"
  done
  let_support_read "$service"
done

run postgres --command 'create role init_complete nologin'
