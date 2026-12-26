# Variable list, format version 1

The variable stars the app searches as the user types (ADR 0008): VSX stars with an ephemeris,
bright and deep enough to time with a small telescope. It holds no comparison stars; those are
fetched for a star when someone adds it. It is published at:

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/variables.json
```

The file is stored gzipped and served with `Content-Encoding: gzip` and `Cache-Control: public,
max-age=86400`. Clients that send `Accept-Encoding: gzip` (OkHttp and URLSession do) download about
0.8 MB rather than 4.6 MB; others get it decompressed by Cloud Storage. Each star is one line, so a
new release reads as a line-by-line diff. The list changes when it is rebuilt
from a new VSX release or its rules change. A format that installed apps couldn't read gets a new
path (`v2`). Additions within v1 are new optional fields, which apps ignore.

## File

```json
{
  "version": 1,
  "vsxVersion": "2026-10-18",
  "credits": [{ "source": "AAVSO International Variable Star Index (VSX), Watson et al. (2006), through VizieR (B/vsx)", "url": "https://www.aavso.org/vsx/" }],
  "variables": [ … ]
}
```

- `vsxVersion` is the VSX release, as VizieR's `B/vsx/vsx` names it.
- `credits` lists every source; the app shows them.
- `variables` is in no particular order. The app sorts and searches it.

## Variable

| Field | Type | Meaning |
|---|---|---|
| `id` | string | `vsx<vsxOid>`. Stable, and never a catalog id or a `targets.json` id. |
| `vsxOid` | integer | VSX's object id, for `https://www.aavso.org/vsx/index.php?view=detail.top&oid=<vsxOid>`. |
| `name` | string | VSX's name (`MP UMa`, `V0703 Sco`). The app matches names after normalising them as it does catalog names, so "V703 Sco" finds "V0703 Sco". |
| `raHours`, `decDegrees` | number | J2000, from VSX. |
| `variableType` | string | VSX's type (`HADS`, `RRAB`, `EA`). |
| `magnitudeBright` | number | Brightest magnitude. |
| `magnitudeFaint`, `magnitudeBand` | number?, string? | Faintest magnitude (when VSX gives an amplitude, the brightest plus it), and the band of both. |
| `periodDays` | number | Period. |
| `periodUncertaintyDays` | number | Half a unit in the last digit VSX gives for the period. A prediction `n` cycles from the epoch is uncertain by about `n × periodUncertaintyDays`. |
| `epochHjd` | number | A maximum or minimum, as a Heliocentric Julian Date, as VSX publishes it. |
| `epochKind` | string | `max` (pulsating stars, timed by maxima) or `min` (eclipsing binaries, timed by minima). |

Predicted events follow `specs/photometry-v1.md`: `epochHjd + n × periodDays`, converted from
heliocentric to geocentric time.

## What is in it

A star is listed when, in VSX:

- it is a confirmed variable (VizieR's `V = 0`);
- it has a period and an epoch;
- it is brighter than 13 at maximum;
- its range is at least 0.1 mag in one band, or VSX gives an amplitude of at least 0.1;
- its type is δ Scuti, HADS or SX Phe; RR Lyrae; a classical or type II Cepheid; or eclipsing
  (EA, EB, EW). Uncertain types (`DSCT:`) and combined types (`DSCT|GDOR`) are left out.

Every star that passes is listed. In VSX 2026-10-18 that is 15,811: 590 δ Scuti, 1,475 RR Lyrae,
861 Cepheids and 12,885 eclipsing binaries. About half can be predicted to within 15 minutes on
2027-01-01; the app shows each star's uncertainty from `periodUncertaintyDays`.
`photometry/out/variables-report.md` gives the counts for each build.
