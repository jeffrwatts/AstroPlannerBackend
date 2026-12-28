# 0005. The app's catalog, built here from source catalogues

- **Status:** Proposed
- **Date:** 2026-12-23

## Amendment 2026-12-28: a few group targets

- **Change.** `catalog/data/groups.csv` lists a few targets that frame several objects in one shot,
  each as an object of its own: the Ghosts of Cassiopeia, the Leo Triplet, Markarian's Chain and
  the Rho Ophiuchi Complex. This relaxes "Objects only" below.
- **Why.** These are known and searched for by their group name, and were in the curated list.
  With "objects only" they could be reached only as a framing saved on one member, under that
  member's name and picture. Which groups qualify is a judgement, not a rule: well-known groups
  and widely photographed fields. Any other group shot stays a framing.
- **How.**
  - A row gives the id, name, centre, sub-type, frame and members.
  - The old curated ids are kept (`ic59ic63`, `leotriplet`, `markarian`, `rhoophiuchi`), so they
    match the photos the website publishes under them.
  - A group has no designations, so each designation still belongs to one object. Its members'
    designations are aliases, so a search for `IC 63` finds IC 63 first and the group too.
  - No size and no catalogs; the frame comes from the row.
  - A member missing from the catalog, or an id already taken, leaves the group out and is
    reported.

## Context

The app's catalog has been a hand-curated list of 96 imaging targets, written in a notebook in
AstroPlannerData and published as `mobile/dso.json`. A public app also needs the objects people
expect: all of Messier and Caldwell, and the Sharpless, Abell, Barnard, Lynds, van den Bergh and Arp
objects imagers shoot. The app will offer the full catalog to browse, and a personal target list
(app ADR "Catalog scopes and the target list") takes over the curated list's job: what this user
shoots.

What the build had to do:
- List every object so it can be found by each of its names, Caldwell numbers included. SIMBAD and
  most online services don't know Caldwell numbers.
- Give angular sizes only from sources that state them. Earlier attempts to fill them in for every
  object were unreliable.
- Give each object a good display name without hand-writing hundreds.
- Never depend on CDS being up. SIMBAD and VizieR at CDS have been unreliable since November 2026.

## Decision

- **A Kotlin job, `:catalog`, in this repository.** It reuses the resolver's bundled OpenNGC
  (`OpenNgcData`), its type mapping and its designation rules (`Designations`).
- **Lists say what's in the catalog** (`catalog/data/`):
  - `messier.csv`: generated from OpenNGC. M 102 is NGC 5866.
  - `caldwell.csv`: our own table of 109 rows.
  - `selections.csv`: everything else, by catalog.
- **Objects only.** The catalog lists single objects, never a group shot. A framing (a centre,
  rotation and frame the user saves from the field-of-view view) is user data, decided with that
  feature.
- **Data comes from the sources.**
  - OpenNGC for anything it knows.
  - Otherwise the catalogue that named the object, from VizieR: Sharpless VII/20, Barnard VII/220A,
    Lynds VII/7A and VII/9, van den Bergh VII/21, ACO VII/110A, Strasbourg-ESO PN V/84,
    Arp VII/192, and Wolf-Rayet III/215.

  Positions and sizes for an object come from the same source.
- **Ids follow one rule:** the key of the object's best designation (`m42`, `ngc7000`, `sh2-155`,
  `b72`).
- **Names are generated, then curated.**
  - The generated name is the source's common name, else the usual designation (M before NGC; a
    Caldwell number last).
  - `names.csv` replaces it where it isn't the one wanted. Each row names its object by any of its
    designations. The generated name stays findable as an alias.
  - It was seeded from the curated list's names and the proposals' names.
  - The report lists objects still named only by a designation.
- **Sizes come from the sources, with overrides.** `sizes.csv` gives a size where no source has
  one (B 72, the Coalsack, clusters of galaxies) or a source is wrong; the report lists any row
  that replaces a source's size.
- **Each object has a frame.** `frameArcmin` is the square field of its thumbnail and hero image,
  worked out from the size (`Framing`), so the image job and the app share one number.
- **Caches are committed.** `fetch` downloads the VizieR tables (CfA mirror first) into
  `catalog/cache/`. `build` reads only committed files, so it is reproducible and runs offline.
- **The output is committed and checked.**
  - `catalog/out/catalog.json` (`specs/catalog-v2.md`) and `catalog/out/report.md` are committed.
  - A test fails if they differ from a fresh build.
  - The report lists:
    - counts per catalog;
    - Messier and Caldwell completeness;
    - Caldwell numbers that disagree with OpenNGC's own (105 of the 109 are cross-checked);
    - anything unresolved;
    - `names.csv` and `sizes.csv` rows that match no object;
    - designation conflicts;
    - objects under 3′ apart;
    - objects without a size.
- **Publishing.** On merge, a workflow uploads `catalog.json` to the sky-image bucket at
  `catalog/v2/catalog.json`, using the image job's identity.

## Consequences

- Curating the catalog means editing three small lists and one names file. A change shows up in
  review as a diff of those files, the report and the generated JSON.
- AstroPlannerData's notebook and `dso.json` are no longer inputs. They stay as they are for the
  website, which they still publish.
- Ids change for the old curated entries whose ids didn't follow the rule (`barnard72` → `b72`)
  and for group shots, which became their member objects. The app doesn't carry them over: its
  saved data starts from the new ids.
- Sizes are missing where no source gives one (mostly galaxy clusters). The app treats a missing
  size as unknown.
- SIMBAD isn't used yet. A later build can add its cross-identifiers once CDS is dependable again,
  without changing the format.
- Data from OpenNGC is CC BY-SA 4.0. The catalog carries a `credits` block, and the app shows it.
