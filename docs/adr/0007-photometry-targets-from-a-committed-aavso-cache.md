# 0007. Photometry targets, built from a committed AAVSO cache

- **Status:** Superseded by app ADR 0032 and the 2026-12-26 amendments to ADR 0008
- **Date:** 2026-12-25

## Context

The app's photometry tab starts small, with phase zero: two δ Scuti stars to time and two Landolt
standard fields to calibrate with. Each needs a position, its AAVSO comparison stars and the chart
they come from, and the variables need an ephemeris to predict maxima. The app has to work offline at
the telescope, so all of this reaches the phone as data it keeps.

The sources:

- **Comparison stars:** AAVSO's Variable Star Plotter (VSP), whose chart API returns JSON. It
  needs no key. AAVSO rate-limits quick requests (a 403 after about three in a row), and its
  terms for serving this data through another service are still to be confirmed with AAVSO.
- **Period and epoch:** VSX, AAVSO's variable star index. VizieR mirrors it as `B/vsx/vsx`, so the
  build reads it from VizieR rather than from AAVSO.
- **Standard fields:** VSP's `special=std_field` returns the Landolt standards around any position
  with UBVRI photometry. SA 98 gave 42 stars in 30′. That includes fields missing from AAVSO's list
  of standard fields, such as the winter Selected Areas.

## Decision

- **A Kotlin job, `:photometry`, built like `:catalog` (ADR 0005).**
  - `photometry/data/targets.csv` lists the targets.
  - `fetch` requests only what `photometry/cache/` lacks: each variable's VSX row from VizieR, and
    each target's VSP chart, 20 seconds apart. Raw answers are committed. AAVSO is asked once per
    target, and again only by `refresh <id>`.
  - `build` writes `photometry/out/targets.json` and a report from the inputs and the caches,
    offline. A test checks the committed output matches its inputs and that a rerun would request
    nothing.
- **One published file**, `photometry/v1/targets.json` in the public bucket (`specs/photometry-v1.md`),
  uploaded by the **Publish photometry** workflow on merge. The app never calls AAVSO.
- **The file reads as a catalog to the sky-image job**, so the existing workflow makes thumbnails,
  heroes and field images for these positions when run with this file.
- **Ephemerides are published as VSX gives them** (heliocentric epoch, period). They come with the
  period's precision, `periodUncertaintyDays`, so the app can show how far a prediction may drift.
  The heliocentric correction depends on the date, so the app applies it.
- **Targets are chosen for ephemerides good to minutes.**
  - The phase-zero variables are ATO J103.0204-08.2002 and MP UMa, from campaign 938, both good to
    about 2 and 5 minutes on 2027-01-01.
  - GSC 03308-00462, in the same campaign, was left out: its period has six decimals and its epoch
    is from 2001, so a prediction could be about 45 minutes off.
  - The fields are SA 95 and SA 98, which are up in winter evenings. SA 98 is due north of
    ATO J103 at the same right ascension, so the two are at nearly the same altitude through the
    night.

## Alternatives

- **The app calling AAVSO:** every phone would add requests to a rate-limited service, and nothing
  would work offline. Rejected.
- **A scheduled poller with a database** (Target Tool, campaigns): the later phases need it for
  targets that change. For a fixed list, a committed cache is reviewable, reproducible and asks
  AAVSO almost nothing.
- **The old notebook's per-target files** (AstroPlannerData `mobile/comp_stars/`): one request per
  target from the phone, no ephemeris precision, and comparison stars capped at 30. Replaced by one
  file.

## Consequences

- Adding a target is a line in `targets.csv`, `fetch`, `build`, and a reviewed pull request. Its
  images come from a sky-image run with `photometry/out/targets.json`.
- The published file is public, like the catalog. AAVSO's terms for redistributing VSP data are to
  be confirmed before the app's public release.
- VSX and VSP data are credited in the file, and the app shows the credits.

## Superseded (2026-12-26)

The phase-zero file (`targets.json`, `data/targets.csv`, `specs/photometry-v1.md`) is retired. The app
adds targets from the photometry index (`specs/photometry-index-v1.md`). The committed-cache approach
lives on for the standard fields (`data/fields.csv`, `cache/vsp/`); the two variables are ordinary
prepared stars (`data/seed-stars.csv`).
