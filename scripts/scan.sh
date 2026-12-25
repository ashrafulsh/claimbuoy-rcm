#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
cd "$root"
socket=()

trivy() {
  docker run --rm --volume "$root:/repo:ro" --volume "$project-trivy:/root/.cache" "${socket[@]}" \
    --workdir /repo "$(image TRIVY)" "$@"
}

secrets() {
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image GITLEAKS)" git --redact --no-banner \
    --log-opts="--full-history --branches --remotes --tags HEAD" .
}

semgrep() {
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image SEMGREP)" semgrep scan --metrics=off "$@"
}

rules() {
  local examples=config/semgrep/examples own=(--config config/semgrep/performance.yaml --config config/semgrep/logs.yaml --config config/semgrep/crypto.yaml) bad rule found
  found=$(semgrep --quiet --vim "${own[@]}" "$examples")
  ! grep -F .good.java <<<"$found" || refuse "a rule refuses its good example"
  while read -r rule; do
    bad=$examples/$rule.bad.java
    [ "$(grep -F "$bad" <<<"$found" | grep -c "$rule")" -eq "$(grep -cE ' bad[A-Z][A-Za-z]*\(' "$bad")" ] ||
      refuse "the rule $rule does not find each of its bad examples"
    echo "PASS $rule finds each bad example and leaves the good ones alone"
  done < <(sed -n 's/^  - id: //p' config/semgrep/*.yaml)
  semgrep --error "${own[@]}" --exclude "/$examples" .
}

code() {
  rules
  semgrep --error --severity ERROR --severity WARNING --exclude mvnw --exclude "/config/semgrep/examples" \
    --exclude-rule java.lang.security.audit.crypto.ecb-cipher.ecb-cipher \
    --config p/java --config p/typescript --config p/dockerfile --config p/github-actions --config p/secrets .
}

files() {
  local folder skipped=(--skip-dirs .local --skip-dirs '**/target' --skip-dirs '**/node_modules')
  while read -r folder; do
    skipped+=(--skip-dirs "${folder%/}")
  done < <(grep -E '^[^#].*/$' .git/info/exclude || true)
  trivy filesystem --scanners vuln,misconfig,secret --severity HIGH,CRITICAL --exit-code 1 --no-progress \
    --ignorefile .trivyignore.yaml --skip-files '**/pom.xml' "${skipped[@]}" .
}

images() {
  local service failed=0 socket=(--volume /var/run/docker.sock:/var/run/docker.sock)
  for service in "${services[@]}"; do
    trivy image --scanners vuln --severity HIGH,CRITICAL --exit-code 1 --no-progress \
      --ignorefile .trivyignore.yaml "claimbuoy/$service:local" || failed=1
  done
  return "$failed"
}

case "${1:-}" in
  secrets | rules | code | files | images) "$1" ;;
  *) echo "usage: scripts/scan.sh secrets|rules|code|files|images" >&2; exit 64 ;;
esac
