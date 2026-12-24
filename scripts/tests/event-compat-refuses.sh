#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
copy=$(mktemp -d)
trap 'rm -rf "$copy"' EXIT
file=contracts/events/cb.probe.v1/ProbeNoted.v1.schema.json
mkdir -p "$copy/scripts" "$copy/$(dirname "$file")"
cp "$root/scripts/check-event-compat.py" "$copy/scripts/"
cd "$copy"
git init --quiet

old='{"type":"object","required":["id"],"properties":{"id":{"type":"string","format":"uuid"},"note":{"type":"string"},"kind":{"type":"string","enum":["A","B"]},"lines":{"type":"array","items":{"type":"object","required":["cents"],"properties":{"cents":{"type":"integer"}}}}}}'
echo "$old" >"$file"
git add .
tree=$(git write-tree)

expect() {
  local wanted=$1 what=$2 content=$3 output status=0
  if [ -n "$content" ]; then echo "$content" >"$file"; else rm "$file"; fi
  output=$(scripts/check-event-compat.py "$tree" 2>&1) || status=$?
  echo "$old" >"$file"
  [ "$status" -eq "$wanted" ] || { echo "FAIL $what: exit $status, expected $wanted: $output"; exit 1; }
  [ "$wanted" -eq 0 ] || grep -qF 'A reader of the old form' <<<"$output" || { echo "FAIL $what: $output"; exit 1; }
}

expect 0 'no change' "$old"
expect 0 'a new optional field' "${old/'"note"'/'"more":{"type":"string"},"note"'}"
expect 1 'a field is removed' "${old/'"note":{"type":"string"},'/}"
expect 1 'a new required field' "${old/'"required":["id"]'/'"required":["id","note"]'}"
expect 1 'a field is not promised any more' "${old/'"required":["id"]'/'"required":[]'}"
expect 1 'a type changed' "${old/'"note":{"type":"string"}'/'"note":{"type":"integer"}'}"
expect 1 'a format changed' "${old/',"format":"uuid"'/}"
expect 1 'a value is added' "${old/'["A","B"]'/'["A","B","C"]'}"
expect 1 'a field inside a list changed' "${old/'"cents":{"type":"integer"}'/'"cents":{"type":"string"}'}"
expect 1 'the schema is gone' ''
