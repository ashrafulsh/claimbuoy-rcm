#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

usage() {
  echo "usage: scripts/rabbit.sh queues | depth <queue> | publish-poison <queue>" >&2
  exit 64
}

api() {
  curl -sSf --config <(printf 'user = "admin:%s"\n' "$(<"$secrets_dir/rabbitmq_admin")") "http://127.0.0.1:21423/api/$1" "${@:2}"
}

case "${1:-}" in
  queues)
    [ $# -eq 1 ] || usage
    api 'queues?columns=name,messages' | tr '{' '\n' | sed -nE 's/.*"messages":([0-9]+),"name":"([^"]+)".*/\1 \2/p' | sort -k2
    ;;
  depth)
    [[ $# -eq 2 && $2 =~ ^cb\.[a-z.-]+$ ]] || usage
    api "queues/%2F/$2?columns=messages_ready,messages_unacknowledged" | sed -E 's/.*"messages_ready":([0-9]+),"messages_unacknowledged":([0-9]+).*/\1 ready, \2 unacked/'
    echo
    ;;
  publish-poison)
    [[ $# -eq 2 && $2 =~ ^cb\.[a-z.-]+$ ]] || usage
    id=$(python3 -c 'import uuid; print(uuid.uuid4())')
    tenant=01941f29-7c00-7000-8000-00000000000a
    event='{\"eventId\":\"'$id'\",\"eventType\":\"Poison\",\"schemaVersion\":1,\"occurredAt\":\"'$(date -u +%FT%TZ)'\",\"tenantId\":\"'$tenant'\",\"payload\":{}}'
    answer=$(api exchanges/%2F/cb.work/publish --header 'Content-Type: application/json' --data \
      '{"routing_key":"'"$2"'","payload_encoding":"string","payload":"'"$event"'","properties":{"message_id":"'"$id"'","delivery_mode":2,"expiration":"1000","headers":{"x-cb-tenant":"'$tenant'"}}}')
    [ "$answer" = '{"routed":true}' ] || refuse "no queue took the message: $answer"
    echo "$id"
    ;;
  *) usage ;;
esac
