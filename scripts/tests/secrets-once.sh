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

for name in billing edi ledger insight; do
  grep -qxE '[0-9a-f]{64}' "$CLAIMBUOY_SECRETS_DIR/master_key_$name" || { echo "FAIL master_key_$name is no key of 32 bytes"; exit 1; }
done
different=$(cat "$CLAIMBUOY_SECRETS_DIR"/master_key_* | fold -w 64 | sort -u | grep -c .)
[ "$different" -eq 4 ] || { echo "FAIL two services share a master key"; exit 1; }
for name in ledger insight; do
  made=$(openssl base64 -A -d -in "$CLAIMBUOY_SECRETS_DIR/transit_private_key_$name" | openssl pkey -inform DER -pubout -outform DER | openssl base64 -A)
  [ "$made" = "$(cat "$CLAIMBUOY_SECRETS_DIR/transit_public_key_$name")" ] || { echo "FAIL the transit keys of $name are no pair"; exit 1; }
  [ "${#made}" -eq 564 ] || { echo "FAIL the transit key of $name has not 3072 bits"; exit 1; }
  form=$(openssl base64 -A -d -in "$CLAIMBUOY_SECRETS_DIR/transit_private_key_$name" | openssl asn1parse -inform DER)
  [[ $form == *rsaEncryption* ]] || { echo "FAIL the transit key of $name is not in the form that Java reads (PKCS 8)"; exit 1; }
done
echo "PASS each service has its own master key and each reader its own key pair"

[ "$(stat -c %a "$CLAIMBUOY_SECRETS_DIR")" = 700 ] || { echo "FAIL the folder is open to others"; exit 1; }
[ -z "$(find "$CLAIMBUOY_SECRETS_DIR" -name '*payersim*' ! -name 'postgres_*' ! -name payersim_mailbox_key)" ] || { echo "FAIL payersim has a login beyond its database and mailbox key"; exit 1; }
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
