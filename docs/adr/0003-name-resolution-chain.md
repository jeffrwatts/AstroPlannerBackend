# 0003. Name resolution through a chain of sources

- **Status:** Proposed
- **Date:** 2026-12-22

## Context

Users add objects that are not in the catalog by typing a catalog ID or a name (AstroPlanner
issue #64, phase 2). The earlier app sent every lookup from the phone to a single SIMBAD TAP
mirror and failed whenever that mirror did. On 2026-12-21, during testing:

- SIMBAD's Harvard mirror did not connect, and CDS's own SIMBAD TAP returned a "Page unavailable"
  HTML page;
- CDS's Sesame redirected to its Harvard mirror, which answered;
- NED answered in under a second.

Sesame also normalises names and knows common names (`ngc7380`, `Wizard Nebula`, `Arp 273`),
which an exact SIMBAD identifier match does not.

## Decision

`:resolver` turns a name into an object by asking sources in order, stopping at the first that
finds it:

1. **Our catalog** (the app's catalog, `specs/catalog-v2.md`), in memory: no network, and the
   answer matches what the app already shows. Matched by any designation or name, so Caldwell
   numbers, which SIMBAD lacks, resolve here.
2. **OpenNGC** (CC BY-SA 4.0), bundled with the service, in memory: every NGC and IC object and
   its addendum, matched by designation, Messier number, common name or other identifier.
3. **SIMBAD**, asked directly through its script interface (which normalises names the way
   Sesame does), on CDS, IDIA (Cape Town) and Harvard CfA in turn. Each mirror gets 2.5 s, and the
   mirror that answered last is asked first next time.
4. **NED's object lookup** (NASA/IPAC, Caltech): independent of CDS.

Failure handling:

- Every source has a timeout (8 s). A failure or timeout moves on to the next source.
- A **circuit breaker** per source skips one that failed 3 times in a row for 5 minutes, then
  lets one request through to test it.
- "Not found" is returned only when every source answered "not found". If any could not answer,
  the result is "unavailable", so a caller never stores a name as unknown because of an outage.

Input and replies:

- Names are checked before anything is sent: at most 64 characters from letters, digits, spaces
  and `+-.'()[]_/*:`. They are URL-encoded or JSON-encoded, never concatenated into a query
  language (SIMBAD's script, below, takes the name as data on its own line).
- The name goes into SIMBAD's script as the last line, `query id <name>`; names admit no line
  breaks or quotes, so they can't add commands.
- Replies are decoded as UTF-8 from bytes: NED's `Content-Type` header is malformed (it repeats
  `content-type:` inside the value), which a strict client rejects.
- SIMBAD's types (`HII`, `OpC`, `IG`) and NED's (`GPair`, `*Cl`) are mapped to the app's types
  and the catalog's subtype names on the backend, so a wrong mapping is fixed without an app
  release. Unknown types become `other`, with the source's code kept as the subtype.

## Consequences

- Lookups keep working while any one source, or CDS as a whole, is down.
- Planned next, in the service that uses this library: a cache of resolved names (Firestore), so a
  name leaves our server only the first time anyone looks it up; bundled reference catalogs
  (OpenNGC and smaller lists), asked after our catalog; a global outbound rate limit.
- Different names for one region can resolve to different SIMBAD objects: `Wizard Nebula` is the
  nebula Sh 2-142, while `NGC 7380` is the cluster inside it, 5′ away. Grouping users' additions
  (issue #64, phase 3) therefore uses positions as well as identifiers.
- NED has no aliases or Galactic nebula detail, and SIMBAD TAP (magnitudes, sizes) is not used
  yet; both can be added as later links of the chain.

## Update, 2026-12-22: OpenNGC and SIMBAD mirrors replace Sesame

Sesame ran only at CDS and at CfA's VizieR. Since CDS's security incident in November 2026 both
have failed together for hours at a time: CDS returns a "Page unavailable" page and redirects
Sesame to CfA, which hangs. Every name outside the catalog and the cache was then "unavailable".
SIMBAD itself is also mirrored at IDIA, which kept answering; the catalog notebook in
AstroPlannerData already used it, and OpenNGC for NGC and IC objects.

- Sesame is replaced by OpenNGC (local) and SIMBAD on three mirrors. Answers stored before the
  change keep `source: sesame`.
- OpenNGC answers most NGC, IC and Messier lookups with no network. Its addendum also places
  `Cave Nebula` correctly at Sh 2-155, where SIMBAD's `NAME Cave Nebula` is Ced 201, 9° away.
- OpenNGC's Caldwell designations (`C009`) are deliberately not matched; Caldwell numbers get a
  name table with the full catalog.
