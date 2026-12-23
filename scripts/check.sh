#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
cd "$root"
logs=$root/target/check
all_groups=(java_tests java_format guards refused_words shell_lint script_tests notices)
groups=()
fast=false

usage() {
  echo "usage: scripts/check.sh [--fast] [--only <group>]..., groups: ${all_groups[*]}" >&2
  exit 64
}

while [ $# -gt 0 ]; do
  case "$1" in
    --fast) fast=true ;;
    --only)
      [[ " ${all_groups[*]} " == *" ${2:-none} "* ]] || usage
      groups+=("$2")
      shift
      ;;
    *) usage ;;
  esac
  shift
done
[ "${#groups[@]}" -gt 0 ] || groups=("${all_groups[@]}")

java_tests() {
  local options=()
  if $fast; then options+=(-DskipITs -Djacoco.skip); fi
  ./mvnw "${options[@]}" verify
}

java_format() {
  ./mvnw -q spotless:check
}

guards() {
  scripts/guards.py
}

refused_words() {
  local list=.local/refused-words.txt
  [ -f "$list" ] || { echo "no local word list, nothing to compare"; return 0; }
  ! git grep -I --untracked -niwFf "$list" -- ':!*package-lock.json' ':!THIRD_PARTY_NOTICES.md'
}

shell_lint() {
  local files
  mapfile -t files < <(git ls-files --cached --others --exclude-standard '*.sh')
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image SHELLCHECK)" \
    --external-sources --source-path=SCRIPTDIR --exclude=SC2016,SC2317,SC2329 "${files[@]}"
}

script_tests() {
  local test failed=0 jobs=()
  for test in scripts/tests/*.sh; do
    "$test" &
    jobs+=($!)
  done
  for test in "${jobs[@]}"; do wait "$test" || failed=1; done
  return "$failed"
}

notices() {
  scripts/notices.sh --self-test
  scripts/notices.sh --check
}

mkdir -p "$logs"
declare -A running
for group in "${groups[@]}"; do
  "$group" >"$logs/$group.log" 2>&1 &
  running[$group]=$!
done

failed=0
for group in "${groups[@]}"; do
  if wait "${running[$group]}"; then
    echo "PASS $group"
  else
    failed=1
    echo "FAIL $group (log: target/check/$group.log)"
    tail -n 40 "$logs/$group.log"
  fi
done

[[ " ${groups[*]} " != *" java_tests "* ]] || awk -F'[:,]' '
  /^\[(INFO|WARNING|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$/ { run += $2; bad += $4 + $6; skipped += $8 }
  END { printf "tests: %d run, %d failed, %d skipped\n", run, bad, skipped }' "$logs/java_tests.log"
exit "$failed"
