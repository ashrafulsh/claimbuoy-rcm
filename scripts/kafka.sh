#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${2:-} =~ ^cb\.[a-z0-9.-]+$ && ( ( ${1:-} = tail && ${3:-1} =~ ^[1-9][0-9]*$ ) || ( ${1:-} = replay-last && $# = 2 ) ) ]] || {
  echo "usage: scripts/kafka.sh tail <topic> [<number of events>] | replay-last <topic>" >&2
  exit 64
}
KAFKA_ADMIN=$(<"$secrets_dir/kafka_admin")
export KAFKA_ADMIN

tool() {
  compose exec -T --env KAFKA_ADMIN --env KAFKA_HEAP_OPTS=-Xmx128m kafka bash -c '
    settings=$(mktemp)
    trap "rm -f $settings" EXIT
    printf "security.protocol=SASL_PLAINTEXT\nsasl.mechanism=PLAIN\nsasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"admin\" password=\"%s\";\n" "$KAFKA_ADMIN" >"$settings"
    name=$0
    "/opt/kafka/bin/kafka-console-$name.sh" --bootstrap-server kafka:9092 --command-config "$settings" "$@" 2>/dev/null' "$@"
}

events() {
  tool consumer --topic "$1" --from-beginning --timeout-ms 4000 --formatter-property print.timestamp=true "${@:2}" </dev/null | sort -t: -k2,2n
}

if [ "$1" = tail ]; then
  events "$2" | tail -n "${3:-1}" | cut -f2-
  exit
fi
last=$(events "$2" --formatter-property print.headers=true --formatter-property print.key=true | tail -n 1 | cut -f2-)
[ -n "$last" ] || { echo "$2 holds no event" >&2; exit 1; }
tool producer --topic "$2" --reader-property parse.headers=true --reader-property parse.key=true <<<"$last"
echo "sent once more: $(cut -f2 <<<"$last")"
