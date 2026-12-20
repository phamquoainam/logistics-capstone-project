#!/bin/sh
set -eu

# Health logs are visible through Docker. Only report the failing stage.
fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

export PGPASSFILE=/run/runtime/pgpass
for file in /run/runtime/database-name "$PGPASSFILE" /run/runtime/ca.crt; do
    [ -r "$file" ] && [ -s "$file" ] || fail ARGOPOST_BACKEND_RUNTIME_MISSING
done
database=$(cat /run/runtime/database-name 2>/dev/null) || fail ARGOPOST_BACKEND_RUNTIME_MISSING
[ -n "$database" ] || fail ARGOPOST_BACKEND_RUNTIME_MISSING

psql -X -w -h postgres -U argopost_runtime -d "$database" -qAt -c 'SELECT 1' >/dev/null 2>&1 ||
    fail ARGOPOST_BACKEND_DATABASE_UNAVAILABLE
curl --fail --silent --cacert /run/runtime/ca.crt https://localhost:8443/api/v1/public-media/hero-network.svg >/dev/null 2>&1 ||
    fail ARGOPOST_BACKEND_HTTPS_UNAVAILABLE
