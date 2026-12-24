#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

report=${1:-$root/services/billing/target/site/jacoco-aggregate/jacoco.csv}
minimum=$(sed -n 's:.*<coverage.minimum>0\.\([0-9]*\)</coverage.minimum>.*:\1:p' "$root/pom.xml")
[ -f "$report" ] || refuse "no report of the libraries: run the integration tests of billing first"

awk -F, -v minimum="$minimum" '
  $1 ~ /platform$/ { missed += $8; covered += $9 }
  END {
    if (missed + covered == 0) { print "FAIL platform is not in the report"; exit 1 }
    percent = 100 * covered / (missed + covered)
    printf "%s platform: %.1f%% of the lines run in the tests of billing, at least %d%% must\n", percent < minimum ? "FAIL" : "PASS", percent, minimum
    exit percent < minimum
  }' "$report"
