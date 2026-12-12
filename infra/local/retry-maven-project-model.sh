#!/bin/sh
set -eu

log=$(mktemp)
trap 'rm -f "$log"' EXIT

if "$@" >"$log" 2>&1; then
    cat "$log"
    exit 0
else
    status=$?
fi
cat "$log"

# A 429 warning on optional metadata does not classify an unrelated failure.
if ! grep -Eq 'Non-resolvable (parent|import) POM.*from/to central \([^)]*\): HTTP Status: 429([^0-9]|$)' "$log"; then
    exit "$status"
fi

printf '%s\n' 'PORTABLE_MAVEN_MODEL_RETRY attempt=2 reason=CENTRAL_HTTP_429' >&2
"$@"
