#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

sed 's/^[A-Z_]*=//' "$root/deploy/compose/images.env" | xargs -P 4 -I {} sh -c 'docker image inspect "$1" >/dev/null 2>&1 || docker pull --quiet "$1"' _ {}
echo "all pinned images are here"
