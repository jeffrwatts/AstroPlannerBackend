# 0005. The app's catalog, built here from source catalogues

- **Status:** Proposed
- **Date:** 2026-12-23

## Context

The app's catalog has been the owner's hand-curated list of 96 imaging targets, written in a
notebook in AstroPlannerData and published as `mobile/dso.json`. A public app also needs the
objects people expect: all of Messier and Caldwell, and the Sharpless, Abell, Barnard, Lynds,
van den Bergh and Arp objects imagers shoot. The app will offer the full catalog to browse
and a personal target list (app ADR "Catalog scopes and the target list").

Four requirements shaped the build:
- The curated list and its notebook must keep working unchanged.
- Every object must be findable by each of its names. That includes Caldwell numbers, which
  SIMBAD and most online services don't know.
- Angular sizes are wanted, but only from sources that state them. Earlier attempts to fill them
  in for every object were unreliable.
- The build must not depend on CDS being up. SIMBAD and VizieR at CDS have been unreliable since
  November 2026.

## Decision

- **A Kotlin job, `:catalog`, in this repository.** It reuses the resolver's bundled OpenNGC
  (`OpenNgcData`), its type mapping and its designation rules (`Designations`). It replaces no
  notebook.
- **Inputs** are small files to review in `catalog/data/`:
  - `messier.csv` (generated from OpenNGC; M 102 is NGC 5866);
  - `caldwell.csv` (our own table of 109 rows);
  - `selections.csv` (the other catalogs' chosen objects).

  AstroPlannerData's published `dso.json` is read as the **Picks**: their ids, names, positions
  and types win.
- **Objects only.** The catalog lists single objects, never a group shot. Seven Picks frame several
  objects (Leo Triplet, Markarian's Chain, Ghosts of Cass, …). `picks-split.csv` lists them as
  their member objects, each one a Pick, so "M 66" finds M 66. Framings (a centre, rotation and
  frame the user saves from the field-of-view view) are user data, decided with that feature.
- **Sources:**
  - OpenNGC for anything it knows.
  - Otherwise the catalogue that named the object, from VizieR: Sharpless VII/20, Barnard
    VII/220A, Lynds VII/7A, van den Bergh VII/21, ACO VII/110A, Strasbourg-ESO PN V/84, and Arp
    VII/192.

  Positions and sizes for an object come from the same source.
- **Caches are committed.** `fetch` downloads the VizieR tables (CfA mirror first) and the Picks
  feed into `catalog/cache/`. `build` reads only committed files, so it is reproducible and runs
  offline.
- **The output is committed and checked.**
  - `catalog/out/catalog.json` (`specs/catalog-v2.md`) and `catalog/out/report.md` are
    committed.
  - A test fails if they differ from a fresh build.
  - The report lists:
    - counts per catalog;
    - Messier and Caldwell completeness;
    - Caldwell numbers that disagree with OpenNGC's own (105 of the 109 are cross-checked);
    - anything unresolved;
    - designation conflicts;
    - objects under 3′ apart;
    - objects without a size.
- **Publishing.** On merge, a workflow uploads `catalog.json` to the sky-image bucket at
  `catalog/v2/catalog.json`, using the image job's identity.

## Consequences

- Reviewing a catalog change means reading a diff of small input files plus the report and the
  generated JSON.
- The Picks stay curated in the notebook. A change there reaches this catalog on the next
  `fetch` and build.
- Sizes are missing where no source gives one (13 of 366 objects, mostly galaxy clusters). The
  app treats a missing size as unknown.
- The seven split Picks' ids leave the catalog. The app maps them to their members when it moves
  to this catalog.
- SIMBAD isn't used yet. A later build can add its cross-identifiers once CDS is dependable
  again, without changing the format.
- Data from OpenNGC is CC BY-SA 4.0. The catalog carries a `credits` block, and the app shows it.
