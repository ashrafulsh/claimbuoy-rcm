#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

usage() {
  echo 'usage: scripts/sql.sh [--tenant A|B|none] billing|edi|ledger|insight "<query>"' >&2
  exit 64
}

tenant=A
if [ "${1:-}" = --tenant ]; then
  tenant=${2:-}
  shift 2 || usage
fi
case "$tenant" in
  A) scope='-c app.tenant_id=01941f29-7c00-7000-8000-00000000000a -c app.practice_scope=*' ;;
  B) scope='-c app.tenant_id=01941f29-7c00-7000-8000-00000000000b -c app.practice_scope=*' ;;
  none) scope= ;;
  *) usage ;;
esac
[[ ${1:-} =~ ^(billing|edi|ledger|insight)$ && $# -eq 2 ]] || usage
PGPASSWORD=$(<"$secrets_dir/postgres_$1_support")
export PGPASSWORD
compose exec -T --env PGPASSWORD --env "PGOPTIONS=$scope" postgres psql --no-psqlrc --set ON_ERROR_STOP=1 --host 127.0.0.1 \
  --username "$1_support" --dbname "$1" --command "$2"
