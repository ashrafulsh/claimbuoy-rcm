#!/usr/bin/env bash
[ "${BASH_VERSINFO[0]}" -ge 5 ] || { echo "the scripts need bash 5, this is $BASH_VERSION; on macOS: brew install bash" >&2; exit 1; }
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
project=claimbuoy-rcm
# shellcheck disable=SC2034
services=(edge billing edi ledger insight payersim)
# shellcheck disable=SC2034
secrets_dir=${CLAIMBUOY_SECRETS_DIR:-$root/.local/secrets}

image() {
  sed -n "s/^$1_IMAGE=//p" "$root/deploy/compose/images.env"
}

compose() {
  local version
  version=$(sha256sum "$root/deploy/compose/images.env" | cut -c1-12)
  IMAGES_VERSION=$version docker compose --project-name "$project" \
    --env-file "$root/deploy/compose/images.env" --file "$root/deploy/compose/compose.yaml" "$@"
}

free_memory_mib() {
  if [ -r /proc/meminfo ]; then
    awk '/^MemAvailable/ { printf "%d", $2 / 1024 }' /proc/meminfo
  else
    vm_stat | awk '
      /page size of/ { size = $8 }
      /^Pages (free|inactive|speculative|purgeable)/ { pages += $NF }
      END { printf "%d", pages * size / 1048576 }'
  fi
}

listening_ports() {
  if command -v ss >/dev/null; then
    ss -Hltnp | awk '{
      port = $4; sub(/.*:/, "", port)
      owner = match($0, /\(\("[^"]+",pid=[0-9]+/) ? substr($0, RSTART + 3, RLENGTH - 3) : "another user"
      sub(/",pid=/, " ", owner)
      print port, "(" owner ")"
    }'
  else
    { lsof -nP -iTCP -sTCP:LISTEN -Fpcn || true; } | awk '
      /^p/ { pid = substr($0, 2) }
      /^c/ { name = substr($0, 2) }
      /^n/ { sub(/.*:/, ""); print $0, "(" name " " pid ")" }'
  fi
}

refuse() {
  echo "$*" >&2
  exit 1
}
