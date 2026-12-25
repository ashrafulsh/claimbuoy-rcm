#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

broker_users=(admin billing edi ledger insight)
redis_users=(edge billing edi ledger insight)
password_names=(
  postgres_{superuser,keycloak} postgres_payersim_{owner,app} payersim_mailbox_key
  postgres_{billing,edi,ledger,insight}_{owner,app,relay,support}
  kafka_{admin,billing,edi,ledger,insight} rabbitmq_{admin,billing,edi,ledger,insight}
  redis_{health,support,edge,billing,edi,ledger,insight}
  elasticsearch_{superuser,insight} keycloak_{admin,edge_client,billing_client,edi_client,ledger_client,insight_client} grafana_admin
)
master_keys=(billing edi ledger insight)
transit_readers=(ledger insight)

secret() {
  cat "$secrets_dir/$1"
}

write_password() {
  [ -s "$secrets_dir/$1" ] || openssl rand -hex 16 | tr -d '\n' >"$secrets_dir/$1"
}

write_master_key() {
  [ -s "$secrets_dir/master_key_$1" ] || openssl rand -hex 32 | tr -d '\n' >"$secrets_dir/master_key_$1"
}

write_transit_pair() {
  local private=$secrets_dir/transit_private_key_$1 public=$secrets_dir/transit_public_key_$1
  [ -s "$private" ] || openssl genpkey -quiet -algorithm RSA -pkeyopt rsa_keygen_bits:3072 |
    openssl pkcs8 -topk8 -nocrypt -outform DER | openssl base64 -A >"$private"
  [ -s "$public" ] || openssl base64 -A -d -in "$private" | openssl pkey -inform DER -pubout -outform DER |
    openssl base64 -A >"$public"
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
  printf '],%s}\n' "$("$root/scripts/broker-rights.py" rabbitmq)"
}

redis_user() {
  printf 'user %s on #%s %s\n' "$1" "$(secret "redis_$1" | openssl dgst -sha256 -r | cut -d' ' -f1)" "$2"
}

redis_conf() {
  local user keys
  echo 'user default off'
  redis_user health '-@all +ping'
  redis_user support '~cb:* -@all +@read +ping'
  for user in "${redis_users[@]}"; do
    keys='~cb:* &cb:* +@all -select'
    [ "$user" != edge ] || keys='~edge:* ~request_rate_limiter.* &edge:* +@all'
    redis_user "$user" "$keys -@admin -@dangerous +info"
  done
  printf 'save ""\nappendonly no\nmaxmemory 64mb\nmaxmemory-policy volatile-ttl\n'
}

init() {
  local name
  umask 022
  mkdir -p "$secrets_dir"
  chmod 700 "$secrets_dir"
  for name in "${password_names[@]}"; do write_password "$name"; done
  for name in "${master_keys[@]}"; do write_master_key "$name"; done
  for name in "${transit_readers[@]}"; do write_transit_pair "$name"; done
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
  [ ! -s "$secrets_dir/demo-users.txt" ] || { echo; secret demo-users.txt; }
}

code() {
  python3 - "$secrets_dir/demo-users.txt" "$1" <<'PYTHON'
import base64
import hmac
import pathlib
import sys
import time

logins = dict(line.split()[::2] for line in pathlib.Path(sys.argv[1]).read_text().splitlines()[1:])
key = logins.get(sys.argv[2], "-")
if key == "-":
    sys.exit(f"{sys.argv[2]} signs in without a one-time code")
digest = hmac.digest(base64.b32decode(key), int(time.time() // 30).to_bytes(8), "sha1")
start = digest[-1] & 15
print(f"{(int.from_bytes(digest[start:start + 4]) & 0x7FFFFFFF) % 1000000:06}")
PYTHON
}

case "${1:-}" in
  init) init ;;
  show) show ;;
  code) code "${2:?user name}" ;;
  *) echo "usage: scripts/secrets.sh init|show|code <user name>" >&2; exit 64 ;;
esac
