#!/usr/bin/env bash
# Checks data files against their format before they are published, and again as phones read them
# after upload. Prints each problem and fails if there is one.
#   specs/checks/check.sh <format> <file>...   e.g. specs/checks/check.sh catalog-v2 catalog/out/catalog.json
# <format> names a rule file in this folder (catalog-v2, equipment-v1, photometry-index-v1,
# photometry-campaigns-v1, photometry-stars-v1).
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
format=${1:?usage: check.sh <format> <file>...}
shift
[ -f "$here/$format.jq" ] || { echo "No rules for format $format"; exit 2; }
status=0
for file in "$@"; do
  if ! problems=$(jq -r -L "$here" -f "$here/$format.jq" "$file" 2>&1); then
    echo "$file: not readable as JSON: $problems"
    status=1
  elif [ -n "$problems" ]; then
    count=$(wc -l <<<"$problems" | tr -d ' ')
    echo "$file: $count problems"
    head -n 40 <<<"$problems" | sed 's/^/  /'
    [ "$count" -gt 40 ] && echo "  and $((count - 40)) more"
    status=1
  fi
done
exit $status
