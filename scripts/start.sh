#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

declare -A profile_mib=([core]=4496 [search]=6224 [full]=7280)
first_port=21400
last_port=21450
vm_reserve_mib=512
watch_seconds=90

usage() {
  echo "usage: scripts/start.sh core|search|full [--no-build] [--check-only] [--docker-free <MiB>] [--host-free <MiB>]" >&2
  exit 64
}

profile=${1:-}
[ -n "${profile_mib[${profile:-none}]:-}" ] || usage
shift
build=true
check_only=false
docker_free=
host_free=
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    --check-only) check_only=true ;;
    --docker-free) docker_free=${2:?MiB}; shift ;;
    --host-free) host_free=${2:?MiB}; shift ;;
    *) usage ;;
  esac
  shift
done
needed=${profile_mib[$profile]}

check_files() {
  local tools=$HOME/.local/opt/ent/env.sh
  [ -f "$root/.gitignore" ] || refuse "cannot start: .gitignore is missing"
  [ ! -f "$tools" ] || [[ ${JAVA_HOME:-} == "$HOME/.local/opt/ent/"* ]] || refuse "cannot start: run first: source $tools"
  docker info >/dev/null 2>&1 || refuse "cannot start: Docker does not answer"
  [ -s "$secrets_dir/postgres_superuser" ] || ! docker volume inspect "${project}_postgres-data" >/dev/null 2>&1 ||
    refuse "cannot start: data of an earlier start exists but its passwords are gone; restore .local/secrets, or delete the data: scripts/stop.sh --delete-data"
}

check_ports() {
  local own busy
  own=$(docker ps --filter "label=com.docker.compose.project=$project" --format '{{.Ports}}' |
    { grep -oE '127\.0\.0\.1:[0-9]+' || true; } | cut -d: -f2 | sort -u)
  busy=$(ss -Hltnp | awk -v first=$first_port -v last=$last_port '
    { port = $4; sub(/.*:/, "", port) }
    port + 0 >= first && port + 0 <= last {
      owner = match($0, /\(\("[^"]+",pid=[0-9]+/) ? substr($0, RSTART + 3, RLENGTH - 3) : "another user"
      sub(/",pid=/, " ", owner)
      print port, "(" owner ")"
    }' | sort -u | { grep -vE "^(${own//$'\n'/|}) " || true; } | paste -sd' ')
  [ -z "$busy" ] || refuse "cannot start: ports $first_port to $last_port must be free, in use: $busy"
}

container_use_mib() {
  local ids
  mapfile -t ids < <(docker ps --quiet "$@")
  [ "${#ids[@]}" -gt 0 ] || { echo 0; return; }
  docker stats --no-stream --format '{{.MemUsage}}' "${ids[@]}" | awk '
    { value = $1 + 0 }
    $1 ~ /GiB/ { value *= 1024 }
    $1 ~ /KiB/ { value /= 1024 }
    { total += value }
    END { printf "%d", total }'
}

vm_held_mib() {
  ps -eo rss=,args= | awk '/[q]emu-system.*docker/ { total += $1 } END { printf "%d", total / 1024 }'
}

check_memory() {
  local all own reusable
  if [ -z "$docker_free" ] || [ -z "$host_free" ]; then
    all=$(container_use_mib)
    own=$(container_use_mib --filter "label=com.docker.compose.project=$project")
  fi
  [ -n "$docker_free" ] ||
    docker_free=$(($(docker info --format '{{.MemTotal}}') / 1048576 - (all - own) - vm_reserve_mib))
  [ "$docker_free" -ge "$needed" ] ||
    refuse "cannot start: Docker machine has $docker_free MiB free, profile $profile needs $needed MiB (Docker Desktop, Settings, Resources, Memory: 10 GiB)"
  if [ -z "$host_free" ]; then
    reusable=$(($(vm_held_mib) - (all - own) - vm_reserve_mib))
    host_free=$(($(awk '/^MemAvailable/ { print $2 }' /proc/meminfo) / 1024 + (reusable > 0 ? reusable : 0)))
  fi
  [ $((host_free * 100)) -ge $((needed * 75)) ] ||
    refuse "cannot start: host has $host_free MiB free, profile $profile needs at least $((needed * 75 / 100)) MiB; close other programs"
  [ $((host_free * 100)) -ge $((needed * 110)) ] ||
    echo "warning: host has $host_free MiB free, profile $profile may use $needed MiB" >&2
}

restarted_containers() {
  local ids
  mapfile -t ids < <(compose --profile full ps --all --quiet)
  [ "${#ids[@]}" -eq 0 ] || docker inspect --format '{{.RestartCount}} {{.Name}}' "${ids[@]}" |
    awk '$1 > 0 { sub("^/", "", $2); print "restarted " $1 " times: " $2 }'
}

check_files
check_ports
check_memory
if $check_only; then
  echo "ready to start $profile"
  exit
fi

mkdir -p "$root/.local"
exec 9>"$root/.local/start.lock"
flock --nonblock 9 || refuse "cannot start: another start is running"
"$root/scripts/secrets.sh" init
if $build; then "$root/scripts/build.sh"; fi

[ "$profile" = core ] || export CLAIMBUOY_SEARCH=true
[ "$profile" != full ] || export CLAIMBUOY_TELEMETRY=true
started=$SECONDS
compose --profile "$profile" up --detach --wait --wait-timeout 120 kafka 9>&- || refuse "cannot start: kafka is not healthy; look with: docker logs $project-kafka-1"
KAFKA_ADMIN=$(<"$secrets_dir/kafka_admin")
export KAFKA_ADMIN
"$root/scripts/broker-rights.py" kafka |
  compose --profile "$profile" run --rm --no-deps --no-TTY --env KAFKA_ADMIN --entrypoint java ledger -Xmx64m \
    -Dslf4j.provider=org.slf4j.helpers.NOP_FallbackServiceProvider -cp 'BOOT-INF/lib/*' \
    io.claimbuoy.platform.messaging.Rights 2>&1 | grep -v SLF4J
if ! compose --profile "$profile" up --detach --wait --wait-timeout 300 9>&-; then
  restarted_containers >&2
  compose --profile "$profile" ps --all --format '{{.Name}} {{.Status}}' | grep -v '(healthy)' >&2 || true
  refuse "cannot start: a container is not healthy; look with: docker logs <name>"
fi
"$root/scripts/seed.sh" people 9>&-
echo "open http://localhost:$first_port, now watching for restarts until second $watch_seconds"
remaining=$((watch_seconds - (SECONDS - started)))
[ "$remaining" -le 0 ] || sleep "$remaining"
restarted=$(restarted_containers)
[ -z "$restarted" ] || refuse "$restarted"
echo "$profile runs, no container restarted"
