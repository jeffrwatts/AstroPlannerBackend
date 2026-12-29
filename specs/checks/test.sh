#!/usr/bin/env bash
# CI: the committed data files pass their checks, and broken copies of them fail.
set -uo pipefail
cd "$(dirname "$0")/../.."
check=specs/checks/check.sh
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failed=0
pass() { "$check" "$@" || failed=1; }
fail() { # fail <name> <format> <file> <jq edit>
  jq "$4" "$3" > "$work/$1.json"
  if "$check" "$2" "$work/$1.json" > /dev/null; then echo "Not caught: $1"; failed=1; fi
}

pass catalog-v2 catalog/out/catalog.json
pass equipment-v1 equipment/equipment.json
pass photometry-index-v1 photometry/out/index.json
pass photometry-stars-v1 photometry/out/fields/*.json

fail catalog-position catalog-v2 catalog/out/catalog.json '.objects[0].raHours = 24.5'
fail catalog-repeated-id catalog-v2 catalog/out/catalog.json '.objects[1].id = .objects[0].id'
fail catalog-empty catalog-v2 catalog/out/catalog.json '.objects = []'
fail equipment-reducer-fits equipment-v1 equipment/equipment.json '.reducers[0].fits = ["no-such-telescope"]'
fail equipment-pixels equipment-v1 equipment/equipment.json '.cameras[0].pixelSizeUm = 0'
fail index-period photometry-index-v1 photometry/out/index.json '(.targets | map(.kind == "variable") | index(true)) as $i | .targets[$i].periodDays = null'
fail field-comparison photometry-stars-v1 photometry/out/fields/sa95.json '.star.comparisonStars[0].bands = [{"band": "V"}]'
fail campaigns-target photometry-campaigns-v1 <(echo '{"version":1,"fetchedAt":"2026-12-28T12:00:05Z","credits":[{"source":"AAVSO"}],"campaigns":[{"id":1,"title":"T","abstract":"","startDate":"2026-01-01","requestedDataTypes":"Photometry","targets":[{"name":"X","raHours":-1}]}]}') '.'

echo '{"version": 2, "objects": [' > "$work/truncated.json"
if "$check" catalog-v2 "$work/truncated.json" > /dev/null; then echo "Not caught: truncated file"; failed=1; fi

[ "$failed" = 0 ] && echo "Format checks: committed files pass, broken copies fail."
exit $failed
