#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

secret() {
  cat "$secrets_dir/$1"
}

verdict() {
  [ "$2" = "$3" ] || { echo "FAIL $1: got \"$2\", expected \"$3\""; exit 1; }
  echo "PASS $1"
}

status_of() {
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

status_as() {
  printf 'user = "%s:%s"\n' "$1" "$2" | status_of --config - "$3"
}

redis_as() {
  local password=$1
  shift
  REDISCLI_AUTH=$password compose exec -T --env REDISCLI_AUTH redis redis-cli "$@" 2>&1 | head -1
}

kafka_as() {
  KAFKA_PROBE=$2 compose exec -T --env KAFKA_PROBE --env KAFKA_HEAP_OPTS=-Xmx128m kafka bash -c '
    settings=$(mktemp)
    trap "rm -f $settings" EXIT
    printf "security.protocol=SASL_PLAINTEXT\nsasl.mechanism=PLAIN\nsasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"%s\" password=\"%s\";\n" "$0" "$KAFKA_PROBE" >"$settings"
    timeout 20 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --command-config "$settings" "$@" 2>&1' "$1" "${@:3}"
}

kafka_login() {
  if kafka_as billing "$1" --list >/dev/null; then echo accepted; else echo refused; fi
}

rabbit_rights() {
  printf 'user = "admin:%s"\n' "$(secret rabbitmq_admin)" |
    curl -sS --config - "http://127.0.0.1:21423/api/$1" | grep -cF "$2" || true
}

verdict "redis refuses a caller without a login" "$(compose exec -T redis redis-cli ping 2>&1 | head -1)" "NOAUTH Authentication required."
verdict "redis lets billing write its keys" "$(redis_as "$(secret redis_billing)" --user billing set cb:probe 1 ex 5)" OK
verdict "redis keeps billing out of other keys" "$(redis_as "$(secret redis_billing)" --user billing get other | cut -d' ' -f1)" NOPERM
verdict "redis support may not write" "$(redis_as "$(secret redis_support)" --user support set cb:probe 1 | cut -d' ' -f1)" NOPERM
for user in support billing; do
  verdict "redis keeps $user out of the sessions" "$(redis_as "$(secret "redis_$user")" --user "$user" select 1 | cut -d' ' -f1)" NOPERM
  verdict "redis keeps $user from reading a session" "$(redis_as "$(secret "redis_$user")" --user "$user" hgetall edge:session:sessions:probe | cut -d' ' -f1)" NOPERM
done
verdict "redis lets edge use its database" "$(redis_as "$(secret redis_edge)" --user edge -n 1 set edge:probe 1 ex 5)" OK
verdict "kafka accepts billing" "$(kafka_login "$(secret kafka_billing)")" accepted
verdict "kafka refuses a wrong password" "$(kafka_login wrong)" refused
topics=$(kafka_as ledger "$(secret kafka_ledger)" --list)
verdict "kafka shows ledger a topic it reads" "$(grep -cx cb.billing.claim.v1 <<<"$topics")" 1
verdict "kafka hides a topic from ledger that it does not read" "$(grep -cx cb.edi.answer.v1 <<<"$topics")" 0
made=$(kafka_as ledger "$(secret kafka_ledger)" --create --topic cb.billing.probe.v1 || true)
verdict "kafka keeps ledger from making a topic of billing" \
  "$(if grep -qE 'Authorization failed|not authorized' <<<"$made"; then echo refused; else echo "$made"; fi)" refused
verdict "rabbitmq lets edi read its queue" "$(rabbit_rights permissions/%2F/edi 'cb\\.edi\\.process-file')" 1
verdict "rabbitmq keeps ledger out of the queues of edi" "$(rabbit_rights permissions/%2F/ledger 'cb\\.edi')" 0
verdict "rabbitmq lets ledger send its own jobs" "$(rabbit_rights topic-permissions/%2F/ledger 'cb\\.ledger\\.send-mail')" 1
verdict "rabbitmq keeps ledger from sending jobs to edi" "$(rabbit_rights topic-permissions/%2F/ledger 'cb\\.edi')" 0
verdict "rabbitmq keeps ledger from changing an exchange" "$(rabbit_rights permissions/%2F/ledger '"configure":"^(cb\\.ledger')" 1
verdict "rabbitmq accepts the admin" "$(status_as admin "$(secret rabbitmq_admin)" http://127.0.0.1:21423/api/whoami)" 200
verdict "rabbitmq has no guest" "$(status_as guest guest http://127.0.0.1:21423/api/whoami)" 401
verdict "postgres lets support read" "$("$root/scripts/sql.sh" billing 'select current_user' | sed -n 3p | tr -d ' ')" billing_support
verdict "postgres keeps payersim in its own database" "$(PGPASSWORD=$(secret postgres_payersim_app) compose exec -T --env PGPASSWORD postgres \
  psql -h 127.0.0.1 -U payersim_app -d billing -c 'select 1' 2>&1 | grep -c 'permission denied')" 1
if [ -n "$(compose ps --quiet elasticsearch 2>/dev/null)" ]; then
  verdict "elasticsearch refuses a caller without a login" "$(status_of http://127.0.0.1:21425/)" 401
  verdict "elasticsearch lets insight use its indexes" "$(status_as insight "$(secret elasticsearch_insight)" 'http://127.0.0.1:21425/cb-*/_count')" 200
  verdict "elasticsearch keeps insight out of the users" "$(status_as insight "$(secret elasticsearch_insight)" http://127.0.0.1:21425/_security/user)" 403
fi
ports=(21400 21410 21411 21412 21414)
[ -z "$(compose ps --quiet insight 2>/dev/null)" ] || ports+=(21413)
for port in "${ports[@]}"; do
  verdict "service on $port is ready" "$(status_of "http://127.0.0.1:$port/actuator/health/readiness")" 200
done
verdict "edge answers 404 for an unknown path" "$(status_of http://127.0.0.1:21400/anything)" 404
verdict "edge refuses a caller without a sign-in" "$(status_of http://127.0.0.1:21400/api/billing/v1/anything)" 401
verdict "billing refuses a caller without a token" "$(status_of http://127.0.0.1:21410/api/billing/v1/me)" 401
"$root/scripts/seed.sh" people >/dev/null
for service in edi ledger; do
  for _ in {1..20}; do
    known=$("$root/scripts/sql.sh" "$service" 'select count(*) from practice_ref' | sed -n 3p | tr -d ' ')
    [ "$known" != 3 ] || break
    sleep 1
  done
  verdict "$service learned the practices of tenant A from the events" "$known" 3
done
for expected in A:3 B:1 none:0; do
  verdict "postgres shows tenant ${expected%:*} ${expected#*:} practices" \
    "$("$root/scripts/sql.sh" --tenant "${expected%:*}" billing 'select count(*) from practice' | sed -n 3p | tr -d ' ')" "${expected#*:}"
done
