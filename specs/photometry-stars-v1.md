# Photometry target files, format version 1

One file per prepared variable star or standard field, with its AAVSO chart and comparison stars
(backend ADR 0008, app ADR 0032). The app downloads the file of each target the user adds; the
index (`specs/photometry-index-v1.md`) says which folder by `kind`:

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/stars/<id>.json    variables
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/fields/<id>.json   standard fields
```

A variable's `<id>` is `vsx` and its VSX OID (`vsx25269`); a field's is its own (`sa98`). Star files
are served with `Cache-Control: public, max-age=300`, field files with `max-age=3600`.

## File

```json
{
  "version": 1,
  "fetchedAt": "2027-01-15",
  "credits": [{ "source": "AAVSO Variable Star Plotter (VSP): comparison stars and chart ids", "url": "https://apps.aavso.org/vsp/" }],
  "star": { "id": "vsx136545", "name": "MP UMa", "kind": "variable", … }
}
```

| Field | Type | Meaning |
|---|---|---|
| `version` | integer | 1. A format installed apps couldn't read gets a new path (`v2`). Additions within v1 are new optional fields, which apps ignore. |
| `fetchedAt` | string | The day (UTC, ISO 8601) the comparison stars last came from VSP. A phone holding an older `fetchedAt` replaces its copy. |
| `credits` | array | Every source the data comes from; the app shows them. |
| `star` | object | The target, below. Named `star` for fields too. |

## Target

| Field | Type | Meaning |
|---|---|---|
| `id` | string | As in the index. |
| `name` | string | The name to show (`MP UMa`, `SA 98`). |
| `kind` | string | `variable` or `standard_field`. |
| `raHours`, `decDegrees` | number | J2000. A variable's position from VSX; a field's centre. |
| `frameArcmin` | integer | The field of its thumbnail and hero image (`specs/sky-images.md`). |
| `auid` | string? | AAVSO Unique Identifier. Variables only. |
| `vsxOid`, `variableType`, `magnitudeBright`, `magnitudeFaint`, `magnitudeBand`, `periodDays`, `periodUncertaintyDays`, `epochHjd`, `epochKind` | | Variables only, as in the index. |
| `chartId` | string | The AAVSO chart the comparison stars come from. Observers give it with each measurement they report. |
| `chartFovArcmin`, `chartMagLimit` | integer, number | That chart's width and faintest magnitude. |
| `comparisonStars` | array | Brightest first by V; see below. For standard fields, every standard VSP lists in the chart. May be empty. |

## Comparison star

| Field | Type | Meaning |
|---|---|---|
| `auid` | string | AAVSO Unique Identifier. |
| `raHours`, `decDegrees` | number | J2000. |
| `label` | string | The chart label: V × 10, rounded (`"89"` is 8.9), as AAVSO charts print it. |
| `bands` | array | `{ "band": "V", "mag": 8.889, "error": 0.02 }` for each band VSP lists (`U`, `B`, `V`, `Rc`, `Ic`, `J`, `H`, `K`). `error` may be absent. |

## Variables: prepared by the photometry worker

Stars reach the Cloud Tasks queue `aavso-chart-requests` two ways, and the private photometry worker
prepares each one:

- **On request:** the app adds a star whose file the bucket doesn't have, and asks the lookup service
  to prepare it (`POST /v1/prepare/{id}`, `specs/openapi.yaml`, app ADR 0033). The answer is 202 with
  no body; the app keeps reading the bucket. At most 100 new stars a day per instance (the service
  runs at most 2); a star already prepared or queued doesn't count.
- **Ahead of time:** `ops/seed-stars.sh` queues the stars of `photometry/data/seed-stars.csv`.

The worker fills the file:

- **From the index:** `id`, `name`, `vsxOid`, `raHours`, `decDegrees`, `variableType`, the magnitude
  range and the ephemeris. Only variables in the index are prepared.
- **From one VSP chart request by name:** `auid`, `chartId` and `comparisonStars`. The chart is
  `chartFovArcmin` 180 (files written before 2026-12-26 have 120), and `chartMagLimit` is at least
  15, one magnitude below the star's faint end for stars that fade past 14, and at most 17.
- **`frameArcmin`:** 30. Survey images for that frame come from the image worker (ADR 0006).
- **No comparison stars:** a chart with none still gives a file, with an empty `comparisonStars`.

A star whose file is younger than 60 days is left as it is when queued again, so a rerun or a retry
asks AAVSO nothing. Queued again after that:

- **Changed:** the file is rewritten if the comparison stars differ.
- **Unchanged:** only `fetchedAt` moves on, and `chartId` stays as it was. VSP issues a new chart id
  for every request, so the id alone is not a change.
- **No overwrites:** every write is conditional on the generation that was read (0 for a new file).

The queue dispatches one task at a time, at most one every 20 seconds.

### Raw answers

Each VSP answer is kept as it came, at `photometry/raw/vsp/<id>/<yyyy-mm-dd>.json`, the first of
each day. Nothing reads them in normal use: they allow a rebuild without asking AAVSO again, and
show what changed between refreshes.

## Standard fields: built from the committed cache

`:photometry`'s build writes each field's file from `photometry/data/fields.csv` and the committed
VSP chart (`specs/photometry-index-v1.md`), and the **Publish photometry** workflow uploads it.
