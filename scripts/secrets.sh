#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

broker_users=(admin billing edi ledger insight)
redis_users=(edge billing edi ledger insight)
password_names=(
  postgres_{superuser,keycloak} postgres_payersim_{owner,app}
  postgres_{billing,edi,ledger,insight}_{owner,app,relay,support}
  kafka_{admin,billing,edi,ledger,insight} rabbitmq_{admin,billing,edi,ledger,insight}
  redis_{health,support,edge,billing,edi,ledger,insight}
  elasticsearch_{superuser,insight} keycloak_admin grafana_admin
)

secret() {
  cat "$secrets_dir/$1"
}

write_password() {
  [ -s "$secrets_dir/$1" ] || openssl rand -hex 16 | tr -d '\n' >"$secrets_dir/$1"
}

kafka_properties() {
  local user
  printf 'listener.name.%s.plain.sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username="admin" password="%s"' \
    "$1" "$(secret kafka_admin)"
  for user in "${broker_users[@]}"; do
    printf ' user_%s="%s"' "$user" "$(secret "kafka_$user")"
  done
  printf ';\n'
}

rabbitmq_hash() {
  local password salt escaped
  password=$(secret "$1")
  salt=$(printf 'salt %s' "$password" | openssl dgst -sha256 -r | cut -c1-8)
  escaped="\\x${salt:0:2}\\x${salt:2:2}\\x${salt:4:2}\\x${salt:6:2}"
  {
    printf '%b' "$escaped"
    { printf '%b' "$escaped"; printf '%s' "$password"; } | openssl dgst -sha256 -binary
  } | openssl base64 -A
}

rabbitmq_definitions() {
  local user tags separator=
  printf '{"vhosts":[{"name":"/"}],"users":['
  for user in "${broker_users[@]}"; do
    tags=
    [ "$user" != admin ] || tags='"administrator"'
    printf '%s{"name":"%s","password_hash":"%s","hashing_algorithm":"rabbit_password_hashing_sha256","tags":[%s]}' \
      "$separator" "$user" "$(rabbitmq_hash "rabbitmq_$user")" "$tags"
    separator=,
  done
  printf '],"permissions":['
  separator=
  for user in "${broker_users[@]}"; do
    printf '%s{"user":"%s","vhost":"/","configure":".*","write":".*","read":".*"}' "$separator" "$user"
    separator=,
  done
  printf ']}\n'
}

redis_user() {
  printf 'user %s on #%s %s\n' "$1" "$(secret "redis_$1" | openssl dgst -sha256 -r | cut -d' ' -f1)" "$2"
}

redis_conf() {
  local user
  echo 'user default off'
  redis_user health '-@all +ping'
  redis_user support '~* -@all +@read +ping'
  for user in "${redis_users[@]}"; do
    redis_user "$user" '~cb:* &cb:* +@all -@admin -@dangerous +info'
  done
  printf 'save ""\nappendonly no\nmaxmemory 64mb\nmaxmemory-policy volatile-ttl\n'
}

init() {
  local name
  umask 022
  mkdir -p "$secrets_dir"
  chmod 700 "$secrets_dir"
  for name in "${password_names[@]}"; do write_password "$name"; done
  { kafka_properties inside; kafka_properties host; } >"$secrets_dir/kafka_properties"
  rabbitmq_definitions >"$secrets_dir/rabbitmq_definitions"
  redis_conf >"$secrets_dir/redis_conf"
  echo "secrets are ready"
}

show() {
  [ -d "$secrets_dir" ] || refuse "no secrets yet: run scripts/secrets.sh init"
  printf '%-10s %-28s %-9s %s\n' \
    Keycloak http://localhost:21426 admin "$(secret keycloak_admin)" \
    RabbitMQ http://localhost:21423 admin "$(secret rabbitmq_admin)" \
    Grafana http://localhost:21430 admin "$(secret grafana_admin)" \
    Search http://localhost:21425 insight "$(secret elasticsearch_insight)"
}

case "${1:-}" in
  init) init ;;
  show) show ;;
  *) echo "usage: scripts/secrets.sh init|show" >&2; exit 64 ;;
esac
