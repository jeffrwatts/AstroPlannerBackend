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

`:resolver` turns a typed name into an object: our catalog first, then CDS Sesame (with its
mirror), then NED, with timeouts and a circuit breaker per source
([ADR 0003](docs/adr/0003-name-resolution-chain.md)). Try it against the real services:

```
./gradlew :resolver:run --args="Wizard Nebula"
```

## Build

```
./gradlew check
```

## Credits

Sky images are from the Digitized Sky Survey (CC BY-NC-SA 4.0), made with CDS hips2fits and NASA
SkyView. Full text: [`ATTRIBUTION` in SurveySources.kt](sky-images/src/main/kotlin/com/jeffrwatts/astroplanner/backend/skyimages/SurveySources.kt).
