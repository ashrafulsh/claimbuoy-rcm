#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

usage() {
  echo "usage: scripts/failure.sh kill-after-send | start-edi" >&2
  exit 64
}

edi() {
  compose --profile core up --detach --no-deps --wait --wait-timeout 120 edi || refuse "edi is not healthy; look with: docker logs $project-edi-1"
}

[ $# -eq 1 ] || usage
case "$1" in
  kill-after-send)
    CLAIMBUOY_EDI_PROFILE=drill edi
    docker update --restart no "$project-edi-1" >/dev/null
    echo "edi stops after the next batch that the partner takes, then: scripts/failure.sh start-edi"
    ;;
  start-edi)
    CLAIMBUOY_EDI_PROFILE='' edi
    echo "edi runs without a planned stop"
    ;;
  *) usage ;;
esac
