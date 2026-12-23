# AstroPlannerBackend

Backend for [AstroPlanner](https://github.com/jeffrwatts/AstroPlanner).

## Sky images

Survey images for the app's field-of-view preview, made once and served from a public Cloud Storage
bucket instead of rendered on request for every phone.

- Format and paths: [`specs/sky-images.md`](specs/sky-images.md)
- Decision: [ADR 0002](docs/adr/0002-sky-images-in-a-cloud-storage-bucket.md)
- The job: `./gradlew :sky-images:run --args="<catalog.json> <out dir> <public base URL>"` makes the
  images the bucket does not have yet, under `<out dir>`. The **Sky images** workflow runs it on
  `main` and uploads the result.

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

## Build

```
./gradlew check
```

## Credits

Sky images are from the Digitized Sky Survey (CC BY-NC-SA 4.0), made with CDS hips2fits and NASA
SkyView. Full text: [`ATTRIBUTION` in SurveySources.kt](sky-images/src/main/kotlin/com/jeffrwatts/astroplanner/backend/skyimages/SurveySources.kt).

## Third-party data

- [OpenNGC](https://github.com/mattiaverga/OpenNGC) by Mattia Verga, CC BY-SA 4.0, bundled in
  `resolver/src/main/resources/openngc/` (version and update steps in its README).
- Lookups query [SIMBAD](https://simbad.cds.unistra.fr) (CDS, Strasbourg, and its mirrors) and the
  [NASA/IPAC Extragalactic Database](https://ned.ipac.caltech.edu).
