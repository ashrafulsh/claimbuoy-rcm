#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${1:-} =~ ^(get|keys|ttl)$ && $# -eq 2 ]] || { echo "usage: scripts/redis.sh get|keys|ttl <key>" >&2; exit 64; }
REDISCLI_AUTH=$(<"$secrets_dir/redis_support")
export REDISCLI_AUTH
compose exec -T --env REDISCLI_AUTH redis redis-cli --user support "$@"
