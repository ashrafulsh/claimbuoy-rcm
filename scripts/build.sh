#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
cd "$root"

in_container() {
  local tool=$1
  shift
  mkdir -p .local/cache
  docker run --rm --user "$(id -u):$(id -g)" --volume "$root:/repo" --workdir /repo \
    --env HOME=/repo/.local/cache --env MAVEN_USER_HOME=/repo/.local/cache/m2 "$(image "$tool")" "$@"
}

build_jars() {
  local arguments=(-q package -DskipTests)
  if [[ $(java -version 2>&1 || true) == *'version "25'* ]]; then
    ./mvnw "${arguments[@]}"
  else
    in_container JDK ./mvnw -Dmaven.repo.local=/repo/.local/cache/m2/repository "${arguments[@]}"
  fi
}

build_images() {
  local service job jobs=()
  for service in "${services[@]}"; do
    docker build --quiet --build-arg "JRE_IMAGE=$(image JRE)" --build-arg "SERVICE=$service" \
      --tag "claimbuoy/$service:local" --file deploy/Dockerfile . >/dev/null &
    jobs+=($!)
  done
  for job in "${jobs[@]}"; do wait "$job"; done
}

case "${1:-all}" in
  all) build_jars; build_images ;;
  jars) build_jars ;;
  images) build_images ;;
  *) echo "usage: scripts/build.sh [jars|images]" >&2; exit 64 ;;
esac
