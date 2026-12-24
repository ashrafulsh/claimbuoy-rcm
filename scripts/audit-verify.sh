#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

copy=
if [ "${1:-}" = --copy ]; then
  copy=${2:-none}
  shift 2 || copy=none
fi
[[ $# -le 1 && ${1:-00000000-0000-0000-0000-000000000000} =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ &&
  ${copy:-billing_tamper} =~ ^(billing|edi|ledger|insight)_tamper$ ]] || {
  echo "usage: scripts/audit-verify.sh [--copy <service>_tamper] [<tenant id>]" >&2
  exit 64
}
options=()
for service in billing edi ledger insight; do
  declare -x "SUPPORT_$service=$(<"$secrets_dir/postgres_${service}_support")"
  options+=(--env "SUPPORT_$service")
done
compose --profile core run --rm --no-deps --no-TTY "${options[@]}" --env JAVA_TOOL_OPTIONS= --entrypoint java ledger \
  -Xmx96m -XX:+UseSerialGC -Dslf4j.provider=org.slf4j.helpers.NOP_FallbackServiceProvider -cp 'BOOT-INF/lib/*' \
  io.claimbuoy.platform.audit.VerifyChains "$copy" "$@" 2> >(grep -vE 'SLF4J|JAVA_TOOL_OPTIONS|Container ' >&2)
