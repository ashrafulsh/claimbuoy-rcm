#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${1:-} =~ ^(billing|edi|ledger|insight)$ && $# -eq 2 ]] ||
  { echo 'usage: scripts/sql.sh billing|edi|ledger|insight "<query>"' >&2; exit 64; }
PGPASSWORD=$(<"$secrets_dir/postgres_$1_support")
export PGPASSWORD
compose exec -T --env PGPASSWORD postgres psql --no-psqlrc --set ON_ERROR_STOP=1 --host 127.0.0.1 \
  --username "$1_support" --dbname "$1" --command "$2"
