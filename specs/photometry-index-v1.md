# Photometry index, format version 1

Everything the app can add to its Photometry tab (app ADR 0032): every star of the variable list
(`specs/variables-v1.md`) and every standard field, one entry each. The app searches it, and the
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
| `name` | string | VSX's name, or the field's name. |
| `raHours`, `decDegrees` | number | J2000; a field's centre. |
| `frameArcmin` | integer | The field of its hero and thumbnail images, which the app finds by the naming rule in `specs/sky-images.md`. 30 for every variable. |
| `vsxOid`, `variableType`, `magnitudeBright`, `magnitudeFaint`, `magnitudeBand`, `periodDays`, `periodUncertaintyDays`, `epochHjd`, `epochKind` | | Variables only, as in `specs/variables-v1.md`. |

## A target's own file

The comparison stars, chart and AUID are in one file per target, in the format of
`specs/photometry-stars-v1.md`:

| Kind | File | Written by |
|---|---|---|
| `variable` | `photometry/v1/stars/<id>.json` | The photometry worker, when the star is first added or due a refresh |
| `standard_field` | `photometry/v1/fields/<id>.json` | `:photometry`'s build, from the committed cache; published by the **Publish photometry** workflow |

A variable that no one has added yet has no file (`404`); the app shows it without comparison stars
until it is prepared (app ADR 0032, phase 2).

## Standard fields

Listed in `photometry/data/fields.csv`, with their sizes from AAVSO's standard field list
(`https://apps.aavso.org/vsd/stdfields`). Each field's chart is one VSP request
(`special=std_field`) at the field's own size, kept in `photometry/cache/vsp/` with the day it came
(`<id>.fetched`).

The equatorial Landolt fields SA 92–115 are listed. Each centre is the mean position of the field's
standards in Landolt (1992, VizieR II/183A), and each chart covers them all: twice the farthest
standard's distance from the centre, plus 10%, rounded up to 30′. The build also writes
`photometry/out/fields.json`, the fields in the catalog's shape; a **Sky images** run on it makes
their images.
