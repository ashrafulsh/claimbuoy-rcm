#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${1:-} = tail && ${2:-} =~ ^cb\.[a-z0-9.-]+$ && ${3:-1} =~ ^[1-9][0-9]*$ ]] || {
  echo "usage: scripts/kafka.sh tail <topic> [<number of events>]" >&2
  exit 64
}
KAFKA_ADMIN=$(<"$secrets_dir/kafka_admin")
export KAFKA_ADMIN
compose exec -T --env KAFKA_ADMIN --env KAFKA_HEAP_OPTS=-Xmx128m kafka bash -c '
  settings=$(mktemp)
  trap "rm -f $settings" EXIT
  printf "security.protocol=SASL_PLAINTEXT\nsasl.mechanism=PLAIN\nsasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"admin\" password=\"%s\";\n" "$KAFKA_ADMIN" >"$settings"
  /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --command-config "$settings" \
    --topic "$0" --from-beginning --timeout-ms 4000 --formatter-property print.timestamp=true 2>/dev/null' "$2" |
  sort -t: -k2,2n | tail -n "${3:-1}" | cut -f2-
