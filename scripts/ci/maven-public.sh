#!/usr/bin/env bash
# Copy only locked public Maven inputs into a fresh directory. Never copy a home,
# settings, local metadata, reports or an untrusted cache tree wholesale.
set -euo pipefail
export LC_ALL=C
[[ $# == 2 ]] || exit 2
manifest="$(cd "$(dirname "$0")" && pwd)/maven-public.sha256"
source_dir=$1
destination=$2
[[ -d "$source_dir" && ! -L "$source_dir" && ! -e "$destination" && ! -L "$destination" ]]
# Each line is a sha256sum record. No absolute paths, switches, empty segments,
# symlinks, mutable snapshots or other file types, even in a modified manifest.
awk '
  length($1) != 64 || $1 !~ /^[0-9a-f]+$/ || $0 != $1 "  " $2 ||
  $2 !~ /^([a-zA-Z0-9_+][a-zA-Z0-9._+-]*\/)+[a-zA-Z0-9_+][a-zA-Z0-9._+-]*\.(pom|jar)$/ ||
  $2 ~ /SNAPSHOT/ || seen[$2]++ {exit 1}
  END {if (!NR) exit 1}
' "$manifest"
bad="$(find "$source_dir" ! -type d ! -type f -print -quit)"
[[ -z "$bad" ]] || { echo 'FAIL: unexpected Maven input type'; exit 1; }
umask 077
mkdir -p -- "$(dirname "$destination")"
stage="$(mktemp -d "$destination.tmp.XXXXXXXX")"
stage="$(cd "$stage" && pwd)"
trap 'rm -rf -- "$stage"' EXIT
(
  cd "$source_dir"
  cut -c67- "$manifest" | xargs -d '\n' cp --parents --no-dereference -t "$stage" --
)
(
  cd "$stage"
  sha256sum --check --strict --status "$manifest"
) || { echo 'FAIL: Maven input digest mismatch'; exit 1; }
mv -T -- "$stage" "$destination"
trap - EXIT
printf 'Verified %s locked Maven inputs\n' "$(wc -l < "$manifest")"
