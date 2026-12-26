# Prepared variable stars, format version 1

A variable star from the published list (`specs/variables-v1.md`) with its AAVSO comparison stars,
prepared the first time anyone adds it and kept for everyone after (backend ADR 0008). One file per
star:

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/stars/<id>.json
```

`<id>` is the list's id, `vsx` and the VSX OID (`vsx25269`). Standard fields have files of the same
shape at `photometry/v1/fields/<id>.json`, with a `standard_field` target in `star`
(`specs/photometry-index-v1.md`). The app gets the file from the lookup
service (`POST /v1/photometry/stars/{id}`, `specs/openapi.yaml`), which answers 202 while the star
is being prepared. The bucket copy is served with `Cache-Control: public, max-age=300`.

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
| `version` | integer | 1. A format installed apps couldn't read gets a new path (`v2`). |
| `fetchedAt` | string | The day (UTC, ISO 8601) the comparison stars last came from VSP. A phone holding an older `fetchedAt` replaces its copy. |
| `credits` | array | Every source, as in `specs/photometry-v1.md`; the app shows them. |
| `star` | object | A target exactly as in `specs/photometry-v1.md`, `kind` `variable`, so the app reads it with the same code. |

How `star` is filled:

- **From the variable list:** `id`, `name`, `vsxOid`, `raHours`, `decDegrees`, `variableType`, the
  magnitude range, and the ephemeris (`periodDays`, `periodUncertaintyDays`, `epochHjd`,
  `epochKind`).
- **From one VSP chart request by name:** `auid`, `chartId` and `comparisonStars`. The chart is
  `chartFovArcmin` 180 (files written before 2026-12-26 have 120), and `chartMagLimit` is at least 15, one magnitude below the star's faint end
  for stars that fade past 14, and at most 17.
- **`frameArcmin`:** 30, as for the phase-zero variables. Survey images for that frame come from the
  image worker (ADR 0006) and are not part of this file.
- **No comparison stars:** a chart with none still gives a file, with an empty `comparisonStars`, so
  the app stops waiting and can say AAVSO has no sequence for the star.

## Refreshing

When a file older than 60 days is requested, the service answers with it and queues a refresh,
named after the star and the month (`vsx136545-202703`), so repeated requests make one refresh.

- **Changed:** the file is rewritten if the comparison stars differ.
- **Unchanged:** only `fetchedAt` moves on, and `chartId` stays as it was. VSP issues a new chart id
  for every request, so the id alone is not a change.
- **No overwrites:** every write is conditional on the generation that was read (0 for a new file),
  so two writers never overwrite each other.

## Raw answers

Each VSP answer is kept as it came, at
`photometry/raw/vsp/<id>/<yyyy-mm-dd>.json`, the first of each day. They allow a rebuild without
asking AAVSO again, and show what changed between refreshes.

## Limits

- Only stars on the published list are prepared.
- The queue (`aavso-chart-requests`) dispatches one task at a time, at most one every 20 seconds.
- Each lookup instance queues at most 100 new stars or refreshes a day. The service runs at most 2
  instances, so at most 200 a day reach AAVSO.
