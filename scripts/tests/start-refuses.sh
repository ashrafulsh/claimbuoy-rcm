#!/usr/bin/env bash
set -euo pipefail

start="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/start.sh"
enough=20000
tools=$HOME/.local/opt/ent
[ ! -f "$tools/env.sh" ] || export JAVA_HOME=$tools/jdk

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
expect 1 "Docker machine has 4559 MiB free, profile core needs 4560 MiB" core --docker-free 4559 --host-free $enough
expect 1 "Docker machine has 7343 MiB free, profile full needs 7344 MiB" full --docker-free 7343 --host-free $enough
expect 1 "host has 4715 MiB free, profile search needs at least 4716 MiB" search --docker-free $enough --host-free 4715
expect 0 "warning: host has 4716 MiB free, profile search may use 6288 MiB" search --docker-free $enough --host-free 4716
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
until grep -q '127.0.0.1:21449 ' < <(ss -Hltn); do sleep 0.1; done
expect 1 "in use: 21449 (python3 $listener)" core --docker-free $enough --host-free $enough
kill -0 "$listener" || { echo "FAIL the other program was stopped"; exit 1; }
echo "PASS the program on the port is untouched"
