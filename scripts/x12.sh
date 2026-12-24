#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

[[ ${1:-} == inspect && $# -eq 2 ]] || { echo "usage: scripts/x12.sh inspect <file>" >&2; exit 64; }
[ -f "$2" ] || refuse "no such file: $2"
file=$(realpath -- "$2")
cd "$root"
./mvnw -q -pl libs/x12 compile
version=$(sed -n 's:.*<staedi.version>\(.*\)</staedi.version>.*:\1:p' libs/x12/pom.xml)
exec java -cp "libs/x12/target/classes:$HOME/.m2/repository/io/xlate/staedi/$version/staedi-$version.jar" \
  io.claimbuoy.x12.Inspect "$file"
