# Photometry index, format version 1

Everything the app can add to its Photometry tab (app ADR 0032): every timeable variable star (see
"Which variables" below) and every standard field, one entry each. The app searches it, and the
standard-field browser lists its fields. It holds no comparison stars; each target's own file does.

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/index.json
```

Stored gzipped and served with `Content-Encoding: gzip` (about 0.75 MB rather than 5.1 MB) and
`Cache-Control: public, max-age=86400`. One entry per line. It is rebuilt with the variable list
or when a field is added. A format installed apps couldn't read gets a new path; additions within
v1 are new optional fields, which apps ignore.

## File

```json
{
  "version": 1,
  "vsxVersion": "2026-10-18",
  "credits": [ … ],
  "targets": [
    {"id":"vsx136545","kind":"variable","name":"MP UMa","raHours":11.343798,"decDegrees":39.35017,"frameArcmin":30,"vsxOid":136545, … },
    {"id":"sa95","kind":"standard_field","name":"SA 95","raHours":3.9033333,"decDegrees":0.2,"frameArcmin":60}
  ]
}
```

- `vsxVersion`: the VSX release the variables come from. The app can skip a download when it is
  unchanged and the fields are too (compare the file's `ETag`).
- `credits`: every source; the app shows them.
- `targets`: in no particular order. Ids are unique across both kinds.

## Entry

| Field | Type | Meaning |
|---|---|---|
| `id` | string | `vsx<vsxOid>` for a variable; the field's id (`sa95`) for a standard field. Never a catalog id. |
| `kind` | string | `variable` or `standard_field`. An app skips kinds it doesn't know. |
| `name` | string | VSX's name (`MP UMa`, `V0703 Sco`), or the field's name. The app matches names after normalising them as it does catalog names, so "V703 Sco" finds "V0703 Sco". |
| `raHours`, `decDegrees` | number | J2000; a field's centre. |
| `frameArcmin` | integer | The field of its hero and thumbnail images, which the app finds by the naming rule in `specs/sky-images.md`. 30 for every variable. |

Variables also carry, from VSX:

| Field | Type | Meaning |
|---|---|---|
| `vsxOid` | integer | VSX's object id, for `https://www.aavso.org/vsx/index.php?view=detail.top&oid=<vsxOid>`. |
| `variableType` | string | VSX's type (`HADS`, `RRAB`, `EA`). |
| `magnitudeBright` | number | Brightest magnitude. |
| `magnitudeFaint`, `magnitudeBand` | number?, string? | Faintest magnitude (when VSX gives an amplitude, the brightest plus it), and the band of both. |
| `periodDays` | number | Period. |
| `periodUncertaintyDays` | number | Half a unit in the last digit VSX gives for the period. A prediction `n` cycles from the epoch is uncertain by about `n × periodUncertaintyDays`. |
| `epochHjd` | number | A maximum or minimum, as a Heliocentric Julian Date, as VSX publishes it. |
| `epochKind` | string | `max` (pulsating stars, timed by maxima) or `min` (eclipsing binaries, timed by minima). |

Predicted events are at `epochHjd + n × periodDays`, converted from heliocentric to geocentric time
for the moment and the star's direction (up to ±8.3 minutes).

## A target's own file

The comparison stars, chart and AUID are in one file per target, in the format of
`specs/photometry-stars-v1.md`:

| Kind | File | Written by |
|---|---|---|
| `variable` | `photometry/v1/stars/<id>.json` | The photometry worker, when the star is first added or due a refresh |
| `standard_field` | `photometry/v1/fields/<id>.json` | `:photometry`'s build, from the committed cache; published by the **Publish photometry** workflow |

A variable not yet prepared has no file (`404`); the app shows it without comparison stars. Stars
are prepared ahead of time with `ops/seed-stars.sh`; preparation on request is app ADR 0032's phase 2.

## Which variables

`:photometry`'s `fetch-variables` asks VizieR for VSX (`B/vsx/vsx`) once and keeps the rows that pass
in `photometry/cache/vsx-list/variables.tsv`. A star is listed when, in VSX:

- it is a confirmed variable (VizieR's `V = 0`);
- it has a period and an epoch;
- it is brighter than 13 at maximum;
- its range is at least 0.1 mag in one band, or VSX gives an amplitude of at least 0.1;
- its type is δ Scuti, HADS or SX Phe; RR Lyrae; a classical or type II Cepheid; or eclipsing
  (EA, EB, EW). Uncertain types (`DSCT:`) and combined types (`DSCT|GDOR`) are left out.

Every star that passes is listed. In VSX 2026-10-18 that is 15,811: 590 δ Scuti, 1,475 RR Lyrae,
861 Cepheids and 12,885 eclipsing binaries. About half can be predicted to within 15 minutes on
2027-01-01. `photometry/out/variables-report.md` gives the counts for each build.

## Standard fields

Listed in `photometry/data/fields.csv`. Each field's chart is one VSP request
(`special=std_field`) at the field's own size, kept in `photometry/cache/vsp/` with the day it came
(`<id>.fetched`).

The equatorial Landolt fields SA 92–115 are listed. Each centre is the mean position of the field's
standards in Landolt (1992, VizieR II/183A), and each chart covers them all: twice the farthest
standard's distance from the centre, plus 10%, rounded up to 30′ (`photometry/out/fields-report.md`
checks each centre against its chart). The build also writes
`photometry/out/fields.json`, the fields in the catalog's shape; a **Sky images** run on it makes
their images.
