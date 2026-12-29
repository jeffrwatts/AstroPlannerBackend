# AstroPlannerBackend

Backend for [AstroPlanner](https://github.com/jeffrwatts/AstroPlanner).

## Sky images

Survey images for the app's field-of-view preview, made once and served from a public Cloud Storage
bucket instead of rendered on request for every phone.

- Format and paths: [`specs/sky-images.md`](specs/sky-images.md)
- Decision: [ADR 0002](docs/adr/0002-sky-images-in-a-cloud-storage-bucket.md)
- Images made on request: the private **sky-image worker** (`ROLE=sky-image-worker`, the lookup
  service's image) takes requests from the Pub/Sub topic `sky-image-requests` and makes whichever
  of an object's four images the bucket lacks. The photometry worker asks for each new
  variable star, and the lookup service for each object it answers from outside the catalog. [ADR 0006](docs/adr/0006-image-requests-through-a-queue.md),
  [`specs/image-requests.md`](specs/image-requests.md); one-time setup:
  [`ops/setup-sky-image-worker.sh`](ops/setup-sky-image-worker.sh). Failed requests wait 7 days in
  `sky-image-requests-dead-pull`.
- The job: `./gradlew :sky-images:run --args="<catalog.json> <out dir> <public base URL>"` makes the
  images the bucket does not have yet, under `<out dir>`. The **Sky images** workflow runs it on
  `main` and uploads the result.

## Catalog

`:catalog` builds the app's full catalog (Messier, Caldwell and chosen
Sharpless, Abell, Barnard, Lynds, van den Bergh and Arp objects) from small input files and committed
source caches, with display names curated in `catalog/data/names.csv` and missing sizes in
`catalog/data/sizes.csv`, wider frames for a few objects in `catalog/data/frames.csv`, and a few group targets (the Leo
Triplet) in `catalog/data/groups.csv` ([ADR 0005](docs/adr/0005-catalog-built-from-source-catalogues.md),
[`specs/catalog-v2.md`](specs/catalog-v2.md)). The **Publish catalog** workflow uploads it on merges to `main`.

```
./gradlew :catalog:run --args=fetch   # refresh catalog/cache (VizieR tables)
./gradlew :catalog:run --args=build   # rebuild catalog/out/catalog.json and report.md, offline
```

## Equipment

`equipment/equipment.json` is the list the app's setup picker offers: telescopes, cameras and smart
telescopes with the numbers that set a field of view ([ADR 0009](docs/adr/0009-equipment-list.md),
[`specs/equipment-v1.md`](specs/equipment-v1.md)). It is curated outside this repository and
committed here; the **Publish equipment** workflow uploads it on merges to `main`.

`:photometry` builds the photometry index, everything the app can add to its Photometry tab, and one
file per standard field ([ADR 0008](docs/adr/0008-variable-star-lookup.md),
[`specs/photometry-index-v1.md`](specs/photometry-index-v1.md), [`specs/photometry-stars-v1.md`](specs/photometry-stars-v1.md)):

- **Variables:** one VizieR query of VSX, whose kept rows are committed in
  `photometry/cache/vsx-list/`: 15,811 stars in VSX 2026-10-18.
- **Standard fields:** `photometry/data/fields.csv` (SA 92–115), with each field's AAVSO VSP chart
  committed in `photometry/cache/vsp/`, so AAVSO is asked once per field.

The **Publish campaigns** workflow publishes AAVSO's current photometry campaigns daily, every
target resolved to a star (ADR 0010, [`specs/photometry-campaigns-v1.md`](specs/photometry-campaigns-v1.md)).

The **Publish photometry** workflow uploads the index and field files on merges to `main`; a
**Sky images** run on `photometry/out/fields.json` (its default) makes the fields' images.

```
./gradlew :photometry:run --args=fetch           # fetch the VSP charts photometry/cache lacks
./gradlew :photometry:run --args="refresh sa98"  # fetch one field's chart again
./gradlew :photometry:run --args=fetch-variables # query VizieR for VSX and keep the variable list's rows
./gradlew :photometry:run --args=build           # rebuild photometry/out/ (index, fields, reports), offline
```

## Name resolution

`:resolver` turns a typed name into an object: our catalog first, then OpenNGC (bundled), then
SIMBAD (on whichever of its three mirrors answers), then NED, with timeouts and a circuit breaker
per source
([ADR 0003](docs/adr/0003-name-resolution-chain.md)). Try it against the real services:

```
./gradlew :resolver:run --args="Wizard Nebula"
```

## Lookup service

`:service` is the Ktor service the app calls to find objects by name: `GET /v1/objects/resolve?name=`
([`specs/openapi.yaml`](specs/openapi.yaml), [ADR 0004](docs/adr/0004-lookup-service-on-cloud-run.md)).
It runs on Cloud Run and is deployed by the **Deploy lookup service** workflow on merges to `main`.

Run it locally, with an in-memory store instead of Firestore:

```
./gradlew :service:run
curl "http://localhost:8080/v1/objects/resolve?name=Wizard%20Nebula"
```

Pause outside lookups (only the catalog and earlier answers are used):

```
gcloud run services update lookup --region us-west1 --update-env-vars OUTSIDE_LOOKUPS=off
```

### Preparing variable stars

The same image runs as the private **photometry worker** (`ROLE=photometry-worker`): for each task in
the Cloud Tasks queue `aavso-chart-requests` (one at a time, one every 20 seconds) it asks AAVSO VSP
for one chart and writes `photometry/v1/stars/<id>.json`
([ADR 0008](docs/adr/0008-variable-star-lookup.md), [`specs/photometry-stars-v1.md`](specs/photometry-stars-v1.md)).
Only variables in the photometry index are prepared. Tasks come from the lookup service's
`POST /v1/prepare/{id}`, which the app calls when it adds a star the bucket doesn't have (202, no body;
100 new stars a day per instance), and from `ops/seed-stars.sh`, run in Cloud Shell, which queues the
stars in `photometry/data/seed-stars.csv`. The workflow deploys the worker with the service.

The queue, its service accounts and their grants are set up once with
[`ops/setup-photometry-preparation.sh`](ops/setup-photometry-preparation.sh).

When the worker gives up on a star after the queue's last attempt, it logs an error and a Cloud
Monitoring alert emails the owner, set up once with
[`ops/setup-monitoring.sh`](ops/setup-monitoring.sh).

Pause preparation (requests are still accepted; queued tasks wait):

```
gcloud tasks queues pause aavso-chart-requests --location us-west1
```

## Build

```
./gradlew check
```

## Checking data files

Every publish workflow checks its file against its format in `specs/` before uploading it
(`specs/checks/check.sh`), and reads it back from its public URL afterwards as phones do
(`specs/checks/readback.sh`), gzip included. A file that fails is not published, and phones keep the
copy they have. CI runs the same checks on the committed files and on broken copies of them
(`specs/checks/test.sh`). Check a file by hand:

```
specs/checks/check.sh catalog-v2 catalog/out/catalog.json
```

## Credits

Sky images are from the Digitized Sky Survey (CC BY-NC-SA 4.0), made with CDS hips2fits and NASA
SkyView. Full text: [`ATTRIBUTION` in SurveySources.kt](sky-images/src/main/kotlin/com/jeffrwatts/astroplanner/backend/skyimages/SurveySources.kt).

## Third-party data

- [OpenNGC](https://github.com/mattiaverga/OpenNGC) by Mattia Verga, CC BY-SA 4.0, bundled in
  `resolver/src/main/resources/openngc/` (version and update steps in its README). The catalog
  built from it is shared under the same licence.
- Source catalogues from [VizieR](https://vizier.cds.unistra.fr) (CDS, Strasbourg), cached in
  `catalog/cache/vizier/`: Sharpless (VII/20), Barnard (VII/220A), Lynds (VII/7A), van den Bergh (VII/21),
  Abell, Corwin & Olowin (VII/110A), Strasbourg-ESO planetary nebulae (V/84), Arp (VII/192),
  Lynds bright nebulae (VII/9), Wolf-Rayet stars (III/215).
- Lookups query [SIMBAD](https://simbad.cds.unistra.fr) (CDS, Strasbourg, and its mirrors) and the
  [NASA/IPAC Extragalactic Database](https://ned.ipac.caltech.edu).
