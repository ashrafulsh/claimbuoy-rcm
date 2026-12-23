#!/usr/bin/env bash
set -euo pipefail

config=/usr/share/elasticsearch/config
cp /roles.yml "$config/roles.yml"
if ! grep -q '^insight:' "$config/users"; then
  /usr/share/elasticsearch/bin/elasticsearch-users useradd insight \
    -p "$(</run/secrets/elasticsearch_insight)" -r claimbuoy_insight
fi
ELASTIC_PASSWORD=$(</run/secrets/elasticsearch_superuser)
export ELASTIC_PASSWORD
exec /usr/local/bin/docker-entrypoint.sh eswrapper
