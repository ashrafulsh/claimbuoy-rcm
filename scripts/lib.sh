#!/usr/bin/env bash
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

refuse() {
  echo "$*" >&2
  exit 1
}
