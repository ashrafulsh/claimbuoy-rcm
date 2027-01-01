#!/usr/bin/env bash
set -euo pipefail

source "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
start=$root/scripts/start.sh
enough=20000
tools=$HOME/.local/opt/ent/env.sh
# shellcheck disable=SC1090
[ ! -f "$tools" ] || source "$tools"

fake=$(mktemp -d)
trap 'rm -rf "$fake"' EXIT
mkdir "$fake/secrets"
echo present >"$fake/secrets/postgres_superuser"
export CLAIMBUOY_SECRETS_DIR=$fake/secrets

expect() {
  local wanted=$1 text=$2 output status=0
  shift 2
  output=$("$start" "$@" --check-only 2>&1) || status=$?
  [ "$status" -eq "$wanted" ] || { echo "FAIL $text: exit $status, expected $wanted: $output"; exit 1; }
  grep -qF "$text" <<<"$output" || { echo "FAIL \"$text\" is missing in: $output"; exit 1; }
  [ "$(wc -l <<<"$output")" -le 2 ] || { echo "FAIL more than one line: $output"; exit 1; }
  echo "PASS $text"
}

expect 0 "ready to start core" core --docker-free $enough --host-free $enough
expect 1 "Docker machine has 4495 MiB free, profile core needs 4496 MiB" core --docker-free 4495 --host-free $enough
expect 1 "Docker machine has 7279 MiB free, profile full needs 7280 MiB" full --docker-free 7279 --host-free $enough
expect 1 "host has 4667 MiB free, profile search needs at least 4668 MiB" search --docker-free $enough --host-free 4667
expect 0 "warning: host has 4668 MiB free, profile search may use 6224 MiB" search --docker-free $enough --host-free 4668
expect 64 "usage:" none

printf '#!/bin/sh\nexit 0\n' >"$fake/docker"
chmod +x "$fake/docker"
CLAIMBUOY_SECRETS_DIR=$fake/none PATH=$fake:$PATH \
  expect 1 "data of an earlier start exists but its passwords are gone" core --docker-free $enough --host-free $enough

python3 -c 'import socket, time
s = socket.socket()
s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
s.bind(("127.0.0.1", 21449))
s.listen()
time.sleep(60)' &
listener=$!
trap 'kill "$listener" 2>/dev/null || true; rm -rf "$fake"' EXIT
until grep -q '^21449 ' < <(listening_ports); do sleep 0.1; done
name=$(ps -o comm= -p "$listener")
expect 1 "in use: 21449 (${name##*/} $listener)" core --docker-free $enough --host-free $enough
kill -0 "$listener" || { echo "FAIL the other program was stopped"; exit 1; }
echo "PASS the program on the port is untouched"
