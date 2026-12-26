# 0006. Survey images for looked-up objects, made through a queue

- **Status:** Proposed
- **Date:** 2026-12-23

## Context

Catalog objects get four survey images from the **Sky images** workflow (ADR 0002,
`specs/sky-images.md`): a thumbnail, a 16:9 hero, and 5° and 10° fields. An object found
through the lookup service (ADR 0004) gets none, so in the app a saved lookup shows a drawn
icon and NASA SkyView's greyscale field.

Making the four images takes about a minute: four hips2fits cut-outs, the 10° one up to 25 s.
That is too slow to do inside a lookup, which the app waits on, and a lookup should not fail
because an image did. The work can also fail on its own: hips2fits answers 502 or 503 now
and then, and the job's runs have needed a retry for a few objects.

The owner's rule:
- every successful lookup should lead to the images, whether or not the user saves the object;
- the images serve everyone who looks the object up later;
- a saved object shows them once they exist.

## Decision

**A Pub/Sub topic between the lookup service and a separate image worker on Cloud Run.**

1. **The lookup answers with the object's frame.** The response gains `sizeArcmin` and
   `frameArcmin`. The frame comes from the catalog's rule (`Framing`), so a looked-up object is
   framed exactly as a catalog one would be. The app keeps `frameArcmin` with a saved object
   and builds the image URLs from it, as for catalog objects.
2. **The service publishes a request** to the topic `sky-image-requests` when a lookup is
   answered by an outside source, which is the first time anyone asks for that name. It doesn't
   publish for catalog answers (the workflow covers those) or for answers from its cache
   (already requested). Publishing doesn't hold up the answer, and a failed publish is logged,
   never returned to the app. Format: `specs/image-requests.md`.
3. **The worker** is the Cloud Run service `sky-image-worker`.
   - It receives each request by **push subscription** and makes whichever of the four images
     the bucket lacks, with the `:sky-images` code the workflow uses.
   - It **never overwrites**: it checks for each image first, and uploads with "only if absent"
     (`ifGenerationMatch=0`). A repeated or duplicate request does no harm.
   - **Limits:** at most 1 instance and 1 request at a time, 10 minutes per request, 1 CPU,
     1 GiB. It makes one request to CDS at a time, as the workflow does.
4. **Failures are retried, then set aside.**
   - The worker answers 2xx when the images exist, or when the request can never succeed (bad
     position); that is logged. It answers 5xx when it should be tried again.
   - Pub/Sub retries with exponential backoff, from 10 s to 10 minutes. After **5 attempts** it
     moves the request to the dead-letter topic `sky-image-requests-dead`. That topic's pull
     subscription keeps requests for 7 days, to read or to publish back.
5. **No keys.** Each part runs as a service account:

   | Account | May do |
   |---|---|
   | `lookup-service` | publish to `sky-image-requests` only |
   | `sky-image-pusher` | invoke the worker; the push subscription sends its OIDC token, which Cloud Run checks before the request reaches the code |
   | `sky-image-worker` | create objects in the sky-image bucket only |

   The worker allows no unauthenticated calls. Setup is a script in `ops/`, which the owner runs
   in Cloud Shell, as for the lookup service.

## Alternatives

- **Make the images inside the lookup.** Rejected: the app would wait a minute, and an image
  failure would turn into a lookup failure or be lost.
- **Let the phone fetch from hips2fits** when the bucket has nothing.
  - Quickest to build, but every phone calls CDS on every view, and images are slower and never
    shared.
  - Rejected. SkyView stays the fallback until the worker has made an object's images.
- **Cloud Tasks** instead of Pub/Sub. It has per-queue rate limits, which would suit CDS. But a
  single-instance worker already gives one-at-a-time, and Pub/Sub's topics, push and pull
  subscriptions and dead-letter topics are the more widely used pattern. Its fan-out lets a
  second consumer (such as recording lookups in a database) join later without touching the
  service.
- **The workflow on a schedule**, over a list of lookups. Rejected: it would need somewhere to
  keep the list, and new objects would wait hours.

## Consequences

- A looked-up object gets the same pictures as a catalog one, about a minute after the first
  lookup, for everyone. Until then the app falls back as it does today.
- **Two new moving parts** (the topic and the worker) to deploy, watch and keep in step with the
  image spec. The worker reuses the job's code, so the images are identical.
- **Cost:**
  - Pub/Sub's free tier (10 GiB a month) covers it many times over.
  - The worker scales to zero and runs about a minute per new object.
  - Images add about 4 MB per object to the bucket.
- **Requests can arrive more than once and in any order**; the "only if absent" upload makes
  that harmless.
- A request that keeps failing waits in the dead-letter subscription and is lost after 7 days.
  Looking the object up again doesn't requeue it (the answer then comes from the cache), so
  failures need someone to read the dead letters.
- A wrong position or frame from an outside source gives wrong images under that position. The
  frame is part of the path, so a later correction gives new images rather than replacing them.

## Amendment, 2026-12-26: variable stars first

The photometry worker (backend ADR 0008) is the first publisher. A star from the variable list has
no images when a user adds it, so the app shows SkyView's greyscale field. After the worker writes
a new star file, it publishes a request with the star's position and its 30′ frame
(`requestedBy: photometry`). A failed publish is logged and does not fail the star.

The worker is built as decided above, with two details settled while building it:
- **The same image as the lookup service**, with `ROLE=sky-image-worker`, as the photometry worker
  is: one build, one deploy workflow. The image code is `:sky-images`' (`ObjectImageMaker`).
- **Concurrency 4, made one at a time inside.** With concurrency 1, Pub/Sub's pushes to a busy
  worker would be refused and use up delivery attempts. Now they wait their turn, and CDS still
  gets one request at a time.

The lookup service's step (publishing for outside answers, with `frameArcmin` in its response)
is unchanged and still to come.

## Amendment, 2026-12-27: the lookup service's step

Built as decided in points 1 and 2, with three details changed:
- **Every answer from outside the catalog asks for images**, not only the first answer from SIMBAD
  or NED:
  - OpenNGC answers (bundled data, added after this ADR) cover NGC and IC objects that aren't in
    the catalog, which have no images either.
  - Answers from the store include ones stored before this step, which were never asked for.
  - Each object is asked for once per instance, and the worker skips images that exist, so a
    repeat costs a Pub/Sub message and four existence checks.
- **Published inside the lookup, with a 3-second timeout.** Cloud Run gives an instance CPU only
  while it answers a request, so a publish left for after the answer may never run. A failed or
  slow publish is logged and the answer is returned anyway; the next lookup of that object asks
  again.
- **The framing rule moved from `:catalog` to `:resolver`** (`Framing`), so the service and the
  catalog build apply the same rule. `sizeArcmin` is OpenNGC's major axis. SIMBAD and NED answers
  have none yet, so they get the frame typical of their kind.

The app keeps `frameArcmin` with a saved object, and shows its pictures as they arrive (app
ADR 0033).

