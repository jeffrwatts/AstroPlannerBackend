#!/usr/bin/env bash
# After an upload: reads the file back from its public URL the way a phone does (following any gzip
# encoding), checks it against its format and compares it with the file that was uploaded.
#   specs/checks/readback.sh <format> <uploaded file> <public URL>
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
format=${1:?usage: readback.sh <format> <file> <url>}
file=${2:?}
url=${3:?}
copy=$(mktemp)
trap 'rm -f "$copy"' EXIT
# The query string skips the edge cache, which may still hold the previous copy.
if ! curl -fsS --compressed --retry 3 -o "$copy" "$url?readback=${GITHUB_RUN_ID:-$RANDOM}"; then
  echo "$url: could not be read back"
  exit 1
fi
"$here/check.sh" "$format" "$copy" || exit 1
if ! cmp -s <(jq -S . "$file") <(jq -S . "$copy"); then
  echo "$url: differs from the file that was uploaded"
  exit 1
fi
