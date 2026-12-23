#!/usr/bin/env bash
set -euo pipefail

secrets="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/secrets.sh"
folder=$(mktemp -d)
trap 'rm -rf "$folder"' EXIT
export CLAIMBUOY_SECRETS_DIR=$folder/secrets

fingerprint() {
  (cd "$CLAIMBUOY_SECRETS_DIR" && sha256sum -- *)
}

mkdir "$CLAIMBUOY_SECRETS_DIR"
touch "$CLAIMBUOY_SECRETS_DIR/redis_billing"
"$secrets" init >/dev/null
first=$(fingerprint)
"$secrets" init >/dev/null
[ "$first" = "$(fingerprint)" ] || { echo "FAIL a second init changed a secret"; exit 1; }
echo "PASS a second init changes nothing"

for name in postgres_superuser postgres_billing_relay keycloak_admin redis_billing; do
  length=$(wc -c <"$CLAIMBUOY_SECRETS_DIR/$name")
  [ "$length" -eq 32 ] || { echo "FAIL $name has $length characters, expected 32"; exit 1; }
done
echo "PASS passwords have 32 characters"

[ "$(stat -c %a "$CLAIMBUOY_SECRETS_DIR")" = 700 ] || { echo "FAIL the folder is open to others"; exit 1; }
[ -z "$(find "$CLAIMBUOY_SECRETS_DIR" -name '*payersim*' ! -name 'postgres_*')" ] || { echo "FAIL payersim has a login beyond its database"; exit 1; }
python3 - "$CLAIMBUOY_SECRETS_DIR" <<'PYTHON'
import base64
import hashlib
import json
import pathlib
import sys

folder = pathlib.Path(sys.argv[1])
users = json.loads((folder / "rabbitmq_definitions").read_text())["users"]
assert [user["name"] for user in users] == ["admin", "billing", "edi", "ledger", "insight"]
for user in users:
    raw = base64.b64decode(user["password_hash"])
    password = (folder / f"rabbitmq_{user['name']}").read_bytes()
    assert raw[4:] == hashlib.sha256(raw[:4] + password).digest(), user["name"]
PYTHON
echo "PASS the folder is private and the broker file matches the passwords"
grep -q Keycloak < <("$secrets" show) || { echo "FAIL show prints no login"; exit 1; }
echo "PASS show prints the local logins"
