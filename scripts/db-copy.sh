#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

drop=false
if [ "${1:-}" = --drop ]; then
  drop=true
  shift
fi
[[ $# -eq 1 && $1 =~ ^(billing|edi|ledger|insight)_tamper$ ]] || {
  echo "usage: scripts/db-copy.sh [--drop] billing_tamper|edi_tamper|ledger_tamper|insight_tamper" >&2
  exit 64
}
copy=$1
service=${copy%_tamper}

run() {
  compose exec -T postgres "$@"
}

if $drop; then
  run dropdb --username postgres "$copy"
  echo "$copy is gone"
  exit
fi
run createdb --username postgres --owner "${service}_owner" "$copy"
run bash -c 'set -o pipefail; pg_dump --username postgres --format custom "$0" | pg_restore --username postgres --exit-on-error --dbname "$1"' "$service" "$copy"
run psql --no-psqlrc --quiet --username postgres --dbname "$copy" \
  --command "revoke all on database $copy from public" \
  --command "grant connect on database $copy to ${service}_support"
echo "$copy is a copy of $service, remove it with: scripts/db-copy.sh --drop $copy"
