#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

mkdir -p "$root/.local"
copy=$(mktemp -d -p "$root/.local")
trap 'rm -rf "$copy"' EXIT
cd "$root"
git ls-files -z --cached --others --exclude-standard | tar --null --create --files-from=- | tar --extract --directory="$copy"
cd "$copy"
git init --quiet
git config core.excludesFile /dev/null

caught() {
  local group=$1 path=$2 content=$3 output kept=
  [ ! -f "$path" ] || kept=$(mktemp -p "$copy/..")
  [ -z "$kept" ] || cp "$path" "$kept"
  mkdir -p "$(dirname "$path")"
  printf '%b\n' "$content" >>"$path"
  if output=$(scripts/check.sh --fast --only "$group" 2>&1); then
    echo "FAIL check.sh accepted: $content in $path"
    exit 1
  fi
  if [ -n "$kept" ]; then mv "$kept" "$path"; else rm "$path"; fi
  grep -qF "$4" <<<"$output" || { echo "FAIL $path failed for another reason: $output"; exit 1; }
  echo "PASS check.sh refuses $path: $4"
}

scripts/check.sh --only guards >/dev/null || { echo "FAIL the clean copy is refused"; exit 1; }
echo 'docs/hidden.*' >>.gitignore
caught guards services/billing/src/main/java/io/claimbuoy/billing/Why.java 'class Why {} // why' 'comment in code'
caught guards services/billing/src/main/resources/db/migration/V9999__why.sql 'select 1; -- why' 'comment in code'
caught guards web/src/why.ts 'export const a = 1 // why' 'comment in code'
caught guards docs/hidden.md 'text' 'a document that git ignores'
caught guards docs/hidden.svg '<svg/>' 'a document that git ignores'
caught guards .github/workflows/ci.yml '      - uses: actions/checkout@v7' 'action without a commit SHA'
sed -i 's/127.0.0.1:21433:1025/127.0.0.1:21533:1025/' deploy/compose/compose.yaml
caught guards deploy/compose/compose.yaml '' 'port outside 21400 to 21450'
