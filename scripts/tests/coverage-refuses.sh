#!/usr/bin/env bash
set -euo pipefail

coverage="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/coverage.sh"
reports=$(mktemp -d)
trap 'rm -r "$reports"' EXIT

answers() {
  local wanted=$1 text=$2 file=$3 output status=0
  output=$("$coverage" "$reports/$file" 2>&1) || status=$?
  [ "$status" -eq "$wanted" ] || { echo "FAIL $text: exit $status, expected $wanted: $output"; exit 1; }
  grep -qF "$text" <<<"$output" || { echo "FAIL \"$text\" is missing in: $output"; exit 1; }
  echo "PASS $text"
}

report() {
  printf 'GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED\n%s\n' "$2" >"$reports/$1"
}

report low.csv 'ClaimBuoy platform,io.claimbuoy.platform.web,Problems,0,0,0,0,21,79'
report enough.csv 'ClaimBuoy platform,io.claimbuoy.platform.web,Problems,0,0,0,0,20,80'
report other.csv 'ClaimBuoy x12,io.claimbuoy.x12,Reader,0,0,0,0,0,90'

answers 1 "FAIL platform: 79.0%" low.csv
answers 0 "PASS platform: 80.0%" enough.csv
answers 1 "FAIL platform is not in the report" other.csv
answers 1 "no report of the libraries" missing.csv
