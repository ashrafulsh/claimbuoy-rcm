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

kafka_topics_with() {
  KAFKA_PROBE=$1 compose exec -T --env KAFKA_PROBE --env KAFKA_HEAP_OPTS=-Xmx128m kafka bash -c '
    printf "security.protocol=SASL_PLAINTEXT\nsasl.mechanism=PLAIN\nsasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"billing\" password=\"%s\";\n" "$KAFKA_PROBE" >/tmp/client.properties
    timeout 20 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --command-config /tmp/client.properties --list >/dev/null 2>&1 && echo accepted || echo refused'
}

verdict "redis refuses a caller without a login" "$(compose exec -T redis redis-cli ping 2>&1 | head -1)" "NOAUTH Authentication required."
verdict "redis lets billing write its keys" "$(redis_as "$(secret redis_billing)" --user billing set cb:probe 1 ex 5)" OK
verdict "redis keeps billing out of other keys" "$(redis_as "$(secret redis_billing)" --user billing get other | cut -d' ' -f1)" NOPERM
verdict "redis support may not write" "$(redis_as "$(secret redis_support)" --user support set cb:probe 1 | cut -d' ' -f1)" NOPERM
verdict "kafka accepts billing" "$(kafka_topics_with "$(secret kafka_billing)")" accepted
verdict "kafka refuses a wrong password" "$(kafka_topics_with wrong)" refused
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
for port in 21400 21410 21411 21412 21414; do
  verdict "service on $port is ready" "$(status_of "http://127.0.0.1:$port/actuator/health/readiness")" 200
done
verdict "edge answers 404 for an unknown path" "$(status_of http://127.0.0.1:21400/api/billing/v1/anything)" 404
