#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${1:-} =~ ^(people|small)$ ]] || { echo "usage: scripts/seed.sh people|small" >&2; exit 64; }

keycloak=http://127.0.0.1:21426
demo=$root/deploy/demo
logins=$secrets_dir/demo-users.txt
with_code=' POSTER BILLING_MANAGER FINANCE_MANAGER TENANT_ADMIN PLATFORM_ADMIN '

make_logins() {
  local username roles code
  [ -s "$logins" ] || printf '%-12s %-26s %s\n' 'user name' password 'secret for one-time codes'
  while IFS=, read -r username _ _ _ roles _; do
    ! grep -qs "^$username " "$logins" || continue
    code=-
    [[ $with_code != *" $roles "* ]] || code=$(openssl rand -hex 10 | tr -d '\n' | base32)
    printf '%-12s %-26s %s\n' "$username" "$(openssl rand -hex 12)" "$code"
  done < <(tail -n +2 "$demo/people.csv")
}

accounts() {
  local username subject name tenant roles password code separator=
  printf '{"ifResourceExists":"%s","users":[' "$1"
  while IFS=, read -r username subject name tenant roles _; do
    read -r _ password code < <(grep "^$username " "$logins")
    printf '%s{"id":"%s","username":"%s","firstName":"%s","email":"%s@example.test","emailVerified":true,"enabled":true,"realmRoles":["%s"]' \
      "$separator" "$subject" "$username" "$name" "$username" "$roles"
    [ -z "$tenant" ] || printf ',"attributes":{"tenant_id":["%s"]}' "$tenant"
    printf ',"credentials":[{"type":"password","value":"%s","temporary":false}' "$password"
    [ "$code" = - ] || printf ',{"type":"otp","userLabel":"demo","secretData":"{\\"value\\":\\"%s\\"}","credentialData":"{\\"subType\\":\\"totp\\",\\"digits\\":6,\\"period\\":30,\\"algorithm\\":\\"HmacSHA1\\"}"}' \
      "$(base32 --decode <<<"$code")"
    printf ']}'
    separator=,
  done < <(tail -n +2 "$demo/people.csv")
  printf ']}'
}

token() {
  printf 'grant_type=password&client_id=admin-cli&username=admin&password=%s' "$(<"$secrets_dir/keycloak_admin")" |
    curl -sSf --data @- "$keycloak/realms/master/protocol/openid-connect/token" |
    sed -E 's/.*"access_token":"([^"]+)".*/\1/'
}

known=SKIP
[ -s "$logins" ] || known=OVERWRITE
(umask 077; make_logins >>"$logins")
accounts "$known" | curl -sSf -o /dev/null --header 'Content-Type: application/json' --data @- \
  --config <(printf 'header = "Authorization: Bearer %s"\n' "$(token)") \
  "$keycloak/admin/realms/claimbuoy/partialImport"
PGPASSWORD=$(<"$secrets_dir/postgres_billing_owner")
export PGPASSWORD
in_billing() {
  compose exec -T --env PGPASSWORD postgres psql --no-psqlrc --quiet --set ON_ERROR_STOP=1 \
    --host 127.0.0.1 --username billing_owner --dbname billing >/dev/null
}
sed '/^\\copy person/r '"$demo/people.csv" "$demo/people.sql" | in_billing
echo "demo people are ready, their passwords are in ${logins#"$root/"}"
[ "$1" = people ] || {
  in_billing <"$demo/reference.sql"
  in_billing <"$demo/contracts.sql"
  echo "demo providers, payers, codes and contracts are ready"
  "$root/scripts/seed-patients.py" "$logins"
}
