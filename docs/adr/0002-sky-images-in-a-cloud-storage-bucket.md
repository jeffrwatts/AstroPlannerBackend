# 0002. Sky images in a Cloud Storage bucket

- **Status:** Proposed
- **Date:** 2026-12-21

## Context

The app's field-of-view preview shows a 5° survey image around each object (app ADR 0018). Today
every phone asks NASA SkyView for it. SkyView renders each image on request: 8–20 seconds,
occasional failures, and load on SkyView that grows with every user. The backend design (app issue
#64) replaces this with images made once and served as static files, keyed by position so that
catalog objects and, later, objects looked up by name share one store.

## Decision

- **Google Cloud Storage**, bucket `astroplanner-sky-images` in project `astroplanner-backend`,
  region us-west1, Standard class. Public files are cached at Google's edge without a load
  balancer; Cloud CDN and a custom domain wait until traffic needs them.
- **Public read without listing:** `allUsers` holds Storage Legacy Object Reader, which reads an
  object by its path but cannot list the bucket.
- **Paths and image format** are specified in `specs/sky-images.md`, with test vectors that the
  app's tests share. An image at a path never changes, so it is served with a one-year,
  `immutable` cache lifetime.
- **Made by a job, not a service.** `:sky-images` is a Kotlin program run by the `Sky images`
  workflow. It checks each catalog position with a `HEAD` request, makes the missing images with
  CDS hips2fits (SkyView as the fallback), one request at a time with a pause, and the workflow
  uploads them. An image partly outside the survey's plates (flat black or white areas, found in the
  dry run at Sh2-224) is rejected rather than stored. The first run covers ten pilot objects (`catalog/pilot.json`) chosen to exercise
  rounding, signs, the 0h/24h wrap, the catalog's farthest north and south, bright cores and large fields.
- **No keys.** The workflow signs in with Workload Identity Federation: GitHub's OIDC token is
  exchanged for the `sky-image-job` service account, which may manage objects in this bucket only,
  and only workflows in this repository may use it. The workflow runs only from `main`.
- **DSS2 colour, unstretched** (`dss2color`). Compared on seven objects against DSS2 red, Pan-STARRS
  colour, DESI Legacy Surveys colour and Mellinger colour: DSS2 colour keeps whole-sky coverage and
  full nebula structure and tells nebulae from galaxies. Pan-STARRS loses extended nebulosity and
  the sky south of −30°; Legacy Surveys is blank over most fields; Mellinger is too soft below a
  few degrees. An asinh stretch brightens the plate joins into rectangles, so colour goes without.
  SkyView's DSS is greyscale, so colour has no fallback.
- **Two field sizes, 5° and 10°**, both 3000 pixels. A short focal length's frame turned on the
  5° image lost its corners (a RedCat 61 with an APS-C camera is 5.4° across the corners); 10°
  lets it turn freely with room to move it, and 12″ per pixel is still finer than a phone shows
  such a frame. A long focal length keeps 5°, where a C8's 1° frame stays sharp; one 10° image
  sharp enough for both would be 6000 pixels, about four times the download. 8° was enough to
  turn the RedCat's frame but not to fit a two-panel mosaic, and cost the same as 10°.
- **Framed hero images and thumbnails** for the details screen and the list, where the owner has
  no photo of the object. One hips2fits cut-out per object, 16:9 to fill the details screen's
  picture: the catalog's `frameArcmin` (3′ to 5°) tall, up to 1200 × 675 pixels and never finer
  than 0.4″ per pixel. The square thumbnail is its centre, shrunk on the runner, so it costs no
  request. Cropping the 5° image instead would leave small objects a few dozen pixels across. Tried
  on 18 objects from 0.2′ to 329′ before building; a square hero was tried first and left bars on
  the 16:9 screen.
- **DSS2 red with an asinh stretch** (`dss2red`), the first images, kept in the bucket. Compared on
  M51: hips2fits' default linear stretch burns out the core; asinh between the 0.5 % and 99.99 %
  levels keeps the spiral and gives a dark sky.
- **Licensing.** DSS data and derived products are CC BY-NC-SA 4.0. AstroPlanner is free with no
  ads or purchases, so this fits; the images carry the DSS acknowledgment and plate copyrights,
  are offered under the same licence, and the app shows the credits. hips2fits and SkyView are
  acknowledged as their providers ask. If the app ever became commercial, DSS would have to be
  replaced (Pan-STARRS1, CC0, covers only the sky north of −30°).

## Consequences

- A catalog object's preview loads from Google's edge in about a second, then from the phone's
  cache; objects without an image still come from SkyView until the job covers them.
- Storage for the full catalog (~1 GB) stays near the free tier; downloads are billed per GB and
  watched by a budget alert.
- Switching surveys or field sizes means a new path prefix and a new run of the job; old images
  stay valid for phones that cached them.
- The workflow's identity can write to the bucket; a change to the workflow is reviewed like any
  other code.
