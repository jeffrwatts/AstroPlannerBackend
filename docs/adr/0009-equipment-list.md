# 0009. Equipment list for the setup picker

- **Status:** Proposed
- **Date:** 2026-12-26

## Context

A setup in the app is a telescope and a camera, and its field of view needs the focal length,
pixel size and pixel array. Users type these in today and often have to look them up. A list of
common equipment lets them pick instead. AstroPlanner issue #36 records the plan.

The numbers come from published specifications. The list was collected once from public retailer
and manufacturer specification pages and curated by hand:
- short Brand + Model names, with aliases for bundles and variants;
- telescopes sold with a mount listed as their tube;
- every camera taking its numbers from its sensor;
- visual-only beginner scopes left out;
- smart telescopes added.

The collection scripts and the per-entry sources are kept outside this repository.

## Decision

- **One JSON file, committed here** as `equipment/equipment.json` (format in
  `specs/equipment-v1.md`), built outside this repository from the curated tables and reviewed as
  a line diff in a pull request.
- **Published to the public bucket** at `equipment/v1/equipment.json` by the **Publish equipment**
  workflow on merges to `main`, the same pattern as the catalog (ADR 0005).
- **Numbers only.** Names, focal lengths, apertures, sensors, pixel sizes and arrays: no
  descriptions, prices, images or links.
- **The app bundles a copy** and replaces it with the bucket's when that is newer, so the picker
  works offline and a list update needs no app release.
- **User submissions later.** Equipment users add may join the list through a reviewed flow
  (issue #36); until then, missing equipment is typed in by hand.

## Consequences

- Updating the list is a pull request here plus a merge; installed apps pick it up within a day.
- The list is only as good as the published specifications. Entries still to confirm against a
  maker's page are tracked with the curated tables, and the user can edit every value the picker
  fills in.
- Coverage today is strongest for ZWO and QHY cameras. Other camera makers, DSLRs and mirrorless
  cameras are added later as data, with no format change.
