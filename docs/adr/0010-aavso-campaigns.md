# 0010. AAVSO campaigns, published daily with every target resolved

- **Status:** Proposed
- **Date:** 2026-12-28

## Context

AAVSO's Observing Campaigns ask observers for photometry of particular stars for a while: novae,
cataclysmic variables, flare stars, δ Scuti stars. The app's Photometry tab should list the current
ones and let a user add their targets.

AAVSO publishes them at `/v2/api/campaigns` (`docs/research/aavso-photometry-sources.md` in the app
repository). Three things shape how to use it:

- **It is rate-limited:** a few quick requests get HTTP 403. The app can't call it from every phone.
- **`active=true` includes stale campaigns** from 2012–2021 with no end date.
- **Targets are names only,** written every way: GCVS (`V0380 Oph`), survey ids (`ASAS J…`,
  `MASTER OT J…`), catalogues (`GSC 03308-00462`, `Gaia DR2 …`), nova designations (`PNV J…`).

Matching names against the photometry index alone resolved 7 of 49 targets on 2026-12-28. The index
holds only stars with an ephemeris, and most campaign stars have none: AAVSO wants them monitored,
not timed.

## Decision

- **A daily job publishes `photometry/v1/campaigns.json`** (`specs/photometry-campaigns-v1.md`):
  the current photometry campaigns, newest first. The **Publish campaigns** workflow runs
  `:photometry`'s `campaigns` command on a schedule and uploads the file; nothing is committed, since
  it changes with AAVSO's list. A failed fetch publishes nothing, so the previous file stays.
- **Every target is resolved by the job,** not the app: the index first, then VSX by name through
  VizieR, then AAVSO's star search for aliases. Each resolved target carries its VSX position, type
  and range, and the index's id scheme (`vsx<oid>`), so the app can add it like any other star. On
  the first run all 58 targets of 16 campaigns resolved.
- **AAVSO is asked gently:** its campaign pages and star searches are 20 seconds apart, star searches
  are capped at 15 a run, and names resolved yesterday are reused from the published file.
- **Same module, same bucket:** the job is a command of `:photometry`, next to the index build, and
  publishes with the identity the other photometry workflows use.
- **Campaign stars are prepared ahead of time.** The photometry worker and the prepare route accept a
  campaign target as well as an index star (the worker loads `campaigns.json` beside the index, and
  reloads it once for an id it doesn't know). After publishing, the workflow queues every resolved
  target without a star file through the same Cloud Tasks queue, so comparison stars and pictures are
  usually ready before anyone adds the star. The app's on-request preparation remains the fallback.

## Consequences

- The app reads one small static file (about 30 KB) and works offline once it has it, as for the
  index (app ADR 0032).
- Campaign stars that aren't in the index have no ephemeris, so the app needs a target without one:
  altitude tonight, comparison stars and pictures, no predicted maxima or minima. The worker's star
  model allows a star with no period, range or ephemeris; its chart then goes to magnitude 15.
- Queueing adds one task per new campaign star (about 56 on the first day, a few a week after). Each
  waits its turn at AAVSO's 20-second spacing, so a user's own request can wait behind a new campaign's
  stars for some minutes.
- The publish workflow's identity may add tasks signed as `aavso-tasks`
  (`ops/setup-photometry-preparation.sh`, run again by the owner).
- Cadence, filters and exposure requests stay in each campaign's abstract and forum thread; the file
  links the thread rather than parsing free text.
- A campaign that ends drops out the next day. A user's added targets stay on their list.
