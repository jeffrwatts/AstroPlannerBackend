# Photometry campaigns, format version 1

AAVSO's current Observing Campaigns that ask for photometry, with every target resolved to a star
(backend ADR 0010). The app lists them in its Photometry tab, and a user adds a campaign's targets
from there.

```
https://storage.googleapis.com/astroplanner-sky-images/photometry/v1/campaigns.json
```

Rebuilt and published daily by the **Publish campaigns** workflow, served with
`Cache-Control: public, max-age=21600`. When AAVSO doesn't answer, the previous day's file stays.
A format installed apps couldn't read gets a new path; additions within v1 are new optional fields,
which apps ignore.

## File

```json
{
  "version": 1,
  "fetchedAt": "2026-12-28T12:00:05Z",
  "credits": [ … ],
  "campaigns": [
    {"id":938,"title":"Finding Phase-Step delta Scuti Variables with Ground-based Observations","abstract":"…",
     "startDate":"2026-07-14","endDate":"2027-04-30","requestedDataTypes":"Photometry",
     "forumUrl":"https://forums.aavso.org/t/observing-campaign-938-…/4789",
     "targets":[{"name":"MP UMa","id":"vsx136545","inIndex":true,"raHours":11.343798,"decDegrees":39.35017, … }]}
  ]
}
```

- `fetchedAt`: when AAVSO was asked (ISO instant, UTC).
- `credits`: every source; the app shows them.
- `campaigns`: newest first by `startDate`, then by `id`. One per line.

## Campaign

| Field | Type | Meaning |
|---|---|---|
| `id` | integer | AAVSO's campaign number. |
| `title`, `abstract` | string | As AAVSO writes them, trimmed. The abstract is plain text and can be long. |
| `startDate` | string | ISO date. |
| `endDate` | string? | ISO date; absent for an open-ended campaign. |
| `requestedDataTypes` | string | As AAVSO writes it: `Photometry`, `Photometry, Spectroscopy`, `Spectroscopy, Photometry`. |
| `forumUrl` | string? | The campaign's AAVSO forum thread: cadence, filters and updates are there, not in this file. |
| `targets` | array | In AAVSO's order, duplicates removed. Can be empty. |

## Which campaigns

From `GET https://api.aavso.org/v2/api/campaigns?active=true`, every page, a campaign is listed when:

- `requested_data_types` mentions photometry; and
- it is current: an `end_date` today or later, or no `end_date` and a `start_date` within the last
  two years. AAVSO's `active` flag also covers campaigns from 2012–2021 with no end date, which this
  leaves out.

## Target

| Field | Type | Meaning |
|---|---|---|
| `name` | string | As the campaign writes it (`V380 Oph`, `HS 0506+7725`, `Gaia DR2 58295423607026048`). |
| `id` | string? | `vsx<oid>`, the photometry index's id scheme. Absent when the name couldn't be resolved. |
| `vsxName` | string? | VSX's name, when it differs from `name` (`V0623 Cam` for `HS 0506+7725`). |
| `inIndex` | boolean? | `true` when the star is in the photometry index too, so it has an ephemeris there. |
| `raHours`, `decDegrees` | number? | J2000, from VSX. |
| `vsxOid` | integer? | VSX's object id. |
| `variableType` | string? | VSX's type (`NL/VY`, `NA`, `BY+UV`). |
| `magnitudeBright`, `magnitudeFaint`, `magnitudeBand` | number?, number?, string? | VSX's range, as in the index; the faint end is the bright end plus the amplitude when VSX gives one. |
| `periodDays` | number? | VSX's period, when it has one. Informational: only index stars have an ephemeris the app predicts from. |

An app shows an unresolved target (no `id`) by name only, without an Add button.

A resolved target's comparison stars are in its star file, `photometry/v1/stars/<id>.json`
(`specs/photometry-stars-v1.md`), as for index variables: the workflow queues every target without
one right after publishing, and `POST /v1/prepare/{id}` accepts campaign ids. A campaign star's file
has no `periodDays`, `epochHjd` or `epochKind` unless the star is in the index.

## How targets are resolved

First answer wins:

1. **The photometry index**, matching names as the app's search does: lower case, letters and digits
   only, a `V` number unpadded (`V0380 Oph` = `V380 Oph`).
2. **Yesterday's file:** a name resolved before is reused, so a day asks only about new names.
3. **VSX through VizieR** (`B/vsx/vsx`), by exact name, then with a `V` number zero-padded to four
   digits as VSX writes it.
4. **AAVSO's star search** (`/v2/api/stars/search/?name=`), for the name VSX uses (survey ids,
   catalogue numbers), then steps 1 and 3 with that name. AAVSO rate-limits quick requests, so these
   are spaced 20 seconds apart and capped at 15 a run; names left over are tried the next day.

The workflow's summary lists every name left unresolved.
