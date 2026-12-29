# 0008. Variable star lookup: a searchable list, prepared on demand

- **Status:** Proposed
- **Date:** 2026-12-25

## Context

Phase zero of photometry (ADR 0007) ships four hand-picked targets. Next, users should be able to
find a variable star by name and add it. When a star is added, its hero and 5° and 10° images
should be made and its AAVSO comparison stars fetched. All of it stays cached on the backend, so the
next person to add the same star costs AAVSO nothing.

Searching is the hard part:

- **VSX has about 10.3 million variables** (AAVSO, 14 December 2026). Most are faint survey
  detections with no ephemeris. No one would time them with a small telescope, and the whole index is
  far too large to ship to a phone.
- **VSX's search is exact-name only.** Type-ahead needs a list known ahead of time.
- **VSX is changing.** AAVSO has frozen VSX 1.0 ahead of VSX 2.0, planned for mid 2027. New
  accounts stopped on 14 December 2026, and new submissions pause a month later. The legacy VSX API
  will be retired within a year, and its replacement is not yet published. The freeze follows a flood
  of poor, AI-generated submissions in late 2026.
- **VizieR mirrors VSX** as `B/vsx/vsx`. The current copy is version 2026-10-18, published
  2026-10-19, so it is frozen too. It is reachable at CDS and at the CfA mirror. ADR 0007 already
  reads ephemerides from it.

### What VSX holds that suits this app

Counted from `B/vsx/vsx` (2026-10-18) on the CfA mirror. All rows are flagged as confirmed variables
(`V = 0`) and have both a period and an epoch:

| Brighter than (max) | All types | δ Sct / HADS / SX Phe | RR Lyrae | Eclipsing EA/EB/EW | Cepheids |
|---|---|---|---|---|---|
| 13 | 118,317 | 3,905 | 1,877 | 21,084 | 1,433 |
| 12 | 59,010 | 1,819 | 592 | 9,369 | 848 |
| 11 | 29,393 | 747 | 177 | 4,503 | 475 |
| 10 | 17,783 | 445 | 55 | 2,420 | 288 |

The most common types under 13 are slow or irregular: SR, MISC, M and ROT. They have no sharp maximum
or minimum to time, so they are left out.

The rows also need an amplitude of at least 0.1 mag, enough to measure with a small telescope.
- **Under 13 with the types above:** a first, loose count gave 25,637. The build (PR #29) is
  stricter. It leaves out uncertain types (`DSCT:`), combined types (`DSCT|GDOR`) and eclipsing
  subtypes without a timed minimum (EC, ED, ESD), and it needs the range in one band. That leaves
  **15,811 stars**: 590 δ Scuti, 1,475 RR Lyrae, 861 Cepheids and 12,885 eclipsing.
- **Size:** about 490 bytes a star in the published format, so about 7.7 MB for all of them, or
  roughly 1.5 MB gzipped. It starts as a 50-star proof of concept (24 KB).
- **The phase-zero variables pass:** MP UMa (DSCT, 0.11 mag) and ATO J103.0204-08.2002 (DSCT,
  0.14 mag).

## Decision

### 1. A published list of timeable variables, searched on the phone

- **Build:** `:photometry` gains a `variables` build. It reads a committed VizieR extract of
  `B/vsx/vsx`, applies the filter above and writes `photometry/v1/variables.json`. The **Publish
  photometry** workflow uploads it.
- **Filter:** confirmed; period and epoch present; brighter than 13 at maximum; δ Sct, HADS, SX Phe,
  RR Lyrae, eclipsing or Cepheid; amplitude ≥ 0.1 mag. The build report gives counts by type, so a
  change to the filter shows up in review.
- **Fields per star:**
  - VSX OID and name;
  - position;
  - type;
  - maximum, minimum and passband;
  - period and epoch;
  - an expected prediction drift on 2027-01-01, from the precision VSX gives the period and the
    cycles since the epoch, as in ADR 0007.
- **The app downloads it once, like the catalog, and searches it offline as the user types.** It uses
  the same name normalisation as the catalog, so "V703 Sco" finds "V0703 Sco". It keeps the list in
  its database: a new table, reviewed with the app's change.
- **Merged into the list:** stars on AAVSO's Target Tool and in active campaigns. They are included
  however faint, because AAVSO is asking for them. How many there are is to be counted with the
  Target Tool key before building. The Target Tool changes, so those entries are refreshed on a
  schedule; the VSX part changes only when the extract does.

### 2. Exact-name lookup for everything else

A name not on the list goes to the lookup service. The service asks VizieR, CDS first and then the
CfA mirror, for that exact name in `B/vsx/vsx`. It never calls the VSX 1.0 API, so that API's
retirement does not affect the app. A star found this way can be added like any other. If it has
no ephemeris, it is added without predicted maxima, and the app says so.

### 3. Preparing a star on first request, cached for everyone after

- **The request:** adding a star calls the lookup service with its OID.
  - If `photometry/v1/stars/<oid>.json` exists in the bucket, it answers with the star, its
    comparison stars and its image paths.
  - If not, it queues the work and answers **202, preparing**. The app shows the star as preparing
    and retries later.
- **Images** go through the existing `sky-image-requests` topic (ADR 0006, `specs/image-requests.md`):
  hero, thumbnail, and the 5° and 10° fields.
- **Comparison stars** need a throttled queue, because AAVSO refuses quick repeated requests.
  - **A Cloud Tasks queue**, `aavso-chart-requests`, set to one dispatch at a time and at most
    one every 20 seconds (`maxConcurrentDispatches: 1`, `maxDispatchesPerSecond: 0.05`). Cloud
    Tasks enforces that rate itself, so AAVSO's limit does not depend on the worker's code or on how
    many instances run.
  - **Each task is named after the star's OID.** If two users add the same star at once, the second
    task is refused as a duplicate, and AAVSO is asked once.
  - **Its worker makes one VSP chart request per task.** It writes the star file and the raw VSP
    answer, the latter kept for rebuilds. A task that fails every retry is logged, since Cloud Tasks
    has no dead-letter queue. *Amended:* the last attempt's failure is logged as an error ("gave up
    after 6 attempts"), and a Cloud Monitoring alert on that line emails the owner at most hourly
    (`ops/setup-monitoring.sh`).
- **Limits:** App Check is enforced on the service, as it is today. A daily cap on new stars
  prepared (proposed 200) bounds what one bad client can ask of AAVSO. Stars already cached are
  never capped.
- **Records refresh when used, after 60 days.** AAVSO's sequence team revises comparison stars
  from time to time, so a record is not kept forever.
  - Each star file carries `fetchedAt`, the date its comparison stars came from VSP.
  - When a star whose file is older than 60 days is requested, the service answers at once with
    the file it has and queues a refresh task in the same Cloud Tasks queue.
  - **Task names:** the task is named after the star and the month, so repeated requests make one
    refresh.
  - **The refresh rewrites the file only if the comparison stars or chart changed;** otherwise it
    updates `fetchedAt`. It writes with a generation match on the file it read, so two writers
    cannot overwrite each other. Each raw VSP answer is kept under its date, so a change can be
    traced.
  - **What gets refreshed:** only stars someone is using. A star added once and never asked for
    again costs AAVSO nothing more. A scheduled refresh of every record would grow with every star
    ever added.
  - **Phones:** the app re-downloads a star's file when the bucket's `fetchedAt` is newer than its
    copy, and replaces that star's comparison stars.
  - **Setting:** 60 days is one setting. The owner can still refresh a star at once. The phase-zero
    targets stay on ADR 0007's committed cache, refreshed by hand.
  - **Rejected: a bucket lifecycle rule deleting files after 60 days.** It needs no code, but the
    next user would wait for "preparing" again, and phones could not tell their copy was stale.

### 4. Ready for VSX 2.0

- **Sources stay behind adapters:** the VizieR extract, the exact-name lookup, and VSP. Moving to
  VSX 2.0's API, or to a later VizieR release built from it, changes the adapters, not the formats.
- **Each record keeps the VSX name and the AAVSO AUID** where VSP gives one, as well as the OID. If
  VSX 2.0 renumbers stars, cached files can still be matched again.
- **After VSX 2.0 launches**, the list is rebuilt from its moderated catalogue. Entries that fail its
  checks drop out.

## Alternatives

- **Type-ahead against a server holding all of VSX** (Postgres with trigram search): it covers every
  star, but a phone can't search 10 million names offline. It also needs a database the backend
  does not yet run, and most results would be stars nobody can time. The database is on the
  backend's roadmap. If users want the long tail, it can serve the exact-name path later.
- **Calling VSX and VSP from the app:** it would not work offline, every phone would hit
  rate-limited services, and the VSX 1.0 API is being retired. Rejected, as in ADR 0007.
- **Pub/Sub for comparison stars,** with one worker instance sleeping between requests: it keeps
  one queue technology alongside ADR 0006. But Pub/Sub has no rate setting, so the 20 seconds would
  hold only while the worker never runs twice at once, retries included, and it would not merge
  duplicate requests. Rejected for this queue; it remains right for images, which need neither.
- **Only the Target Tool list:** small and always relevant, but it leaves out well-known bright
  stars that no campaign is asking for right now.

## Consequences

- **What the user gets:** type-ahead over about 16,000 timeable stars works at the telescope with no
  signal. Any other VSX star is still reachable by exact name.
- **What AAVSO sees:** one VSP request for each star the first time anyone adds it, and at most one
  every 60 days afterwards while the star is in use, 20 seconds apart.
  The VizieR extract is fetched once per release.
- **New cloud resources** (a task queue, a worker, bucket paths) and a new published format
  (`photometry/v1/variables.json` and star files, each specified in `specs/` before building) need
  the owner's review.
- **Terms still to confirm with AAVSO:**
  - redistributing VSX-derived lists and VSP comparison stars, already open from ADR 0007;
  - the licence on the VizieR copy.

  This design should go with that conversation.
- **Delivery, in steps:**
  1. The list build and spec (backend).
  2. App search over the list (app; schema change).
  3. On-demand preparation (backend: queue, worker, endpoint).
  4. Exact-name lookup.

  Each step is useful on its own.

## Amendment (2026-12-26): the app reads the bucket

App ADR 0032 moves the app's read path to static files: the app searches the photometry index
(`specs/photometry-index-v1.md`, the variable list plus the standard fields) and reads each target's
own file from the bucket, with no lookup-service call. Preparation on request (this ADR's step 3)
stays as it is and is redesigned with deep-sky lookups in that ADR's phase 2. Until then,
`ops/seed-stars.sh` prepares a chosen list of stars ahead of time. `variables.json` and
`targets.json` are still published for installed apps.

## Amendment (2026-12-26): old files and the app's endpoint retired

- `variables.json` and `targets.json` are no longer built or published, and `specs/variables-v1.md`
  and `specs/photometry-v1.md` are removed. The variable list's rules and fields are in
  `specs/photometry-index-v1.md`; the target and comparison-star fields are in
  `specs/photometry-stars-v1.md`.
- The photometry worker reads the stars it may prepare from the index's variables.
- The lookup service's `POST /v1/photometry/stars/{id}`, its daily quota and its queue client are
  removed: no app calls them. Tasks are queued only by `ops/seed-stars.sh` until phase 2 of app
  ADR 0032 designs preparation on request; that design starts from this ADR's step 3 in the history.
- A star file younger than 60 days is left as it is when queued again, so re-preparing one sooner
  means deleting its file first.

## Amendment (2026-12-26): preparation on request returns, as a 202-only route

App ADR 0033 brings preparation on request back as `POST /v1/prepare/{id}`. It queues the star and
answers 202 with no body: the app reads the star's file from the bucket, never from the service. A
star already prepared or queued is accepted without using the daily quota of 100 new stars per
instance. Stale files are not refreshed on request.

