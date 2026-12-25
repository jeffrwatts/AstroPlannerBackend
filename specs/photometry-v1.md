# Photometry targets, format version 1

Variable stars to time and standard fields to calibrate with, each with its AAVSO comparison stars,
for the app's Photometry tab (ADR 0007). It is published at:

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/targets.json
```

The file is served with `Cache-Control: public, max-age=3600`. A format that installed apps couldn't
read gets a new path (`v2`). Additions within v1 are new optional fields, which apps ignore.

## File

```json
{
  "version": 1,
  "credits": [{ "source": "AAVSO Variable Star Plotter (VSP): comparison stars and chart ids", "url": "https://apps.aavso.org/vsp/" }],
  "objects": [ … ]
}
```

`credits` lists every source the data comes from; the app shows them. The list is named `objects`,
and each object has `id`, `name`, `raHours`, `decDegrees` and `frameArcmin`, so the sky-image job
reads this file as it reads the catalog and makes the same images for these positions.

## Target

| Field | Type | Meaning |
|---|---|---|
| `id` | string | Stable lowercase id (`mpuma`, `sa98`). Never one the catalog uses; the build checks. |
| `name` | string | The name to show (`MP UMa`, `SA 98`). |
| `kind` | string | `variable`: a variable star to time. `standard_field`: a field of Landolt standards, for transformation coefficients. |
| `raHours`, `decDegrees` | number | J2000. A variable's position from VSX; a field's centre, within about 1.5′ of its standards' mean position. |
| `frameArcmin` | integer | The field of its thumbnail and hero image (`specs/sky-images.md`). |
| `auid` | string? | AAVSO Unique Identifier. Variables only. |
| `vsxOid` | integer? | VSX's object id, for `https://www.aavso.org/vsx/index.php?view=detail.top&oid=<vsxOid>`. Variables only. |
| `variableType` | string? | VSX's type (`DSCT`). Variables only. |
| `magnitudeBright`, `magnitudeFaint`, `magnitudeBand` | number?, number?, string? | The range VSX gives. Variables only. |
| `periodDays` | number? | Present with `epochHjd` and `epochKind`, for variables that have an ephemeris. |
| `periodUncertaintyDays` | number? | Half a unit in the last digit VSX gives for the period. A prediction `n` cycles from the epoch is uncertain by about `n × periodUncertaintyDays`. |
| `epochHjd` | number? | A maximum or minimum, as a Heliocentric Julian Date, as VSX publishes it. |
| `epochKind` | string? | `max`: pulsating stars, timed by maxima. `min`: eclipsing binaries, timed by minima. |
| `chartId` | string | The AAVSO chart the comparison stars come from. Observers give it with each measurement they report. |
| `chartFovArcmin`, `chartMagLimit` | integer, number | That chart's width and faintest magnitude. |
| `comparisonStars` | array | Brightest first by V; see below. For standard fields, every standard VSP lists in the chart. |

Predicted events are at `epochHjd + n × periodDays`, converted from heliocentric to geocentric time
for the moment and the target's direction (up to ±8.3 minutes).

## Comparison star

| Field | Type | Meaning |
|---|---|---|
| `auid` | string | AAVSO Unique Identifier. |
| `raHours`, `decDegrees` | number | J2000. |
| `label` | string | The chart label: V × 10, rounded (`"89"` is 8.9), as AAVSO charts print it. |
| `bands` | array | `{ "band": "V", "mag": 8.889, "error": 0.02 }` for each band VSP lists (`U`, `B`, `V`, `Rc`, `Ic`, `J`, `H`, `K`). `error` may be absent. |
