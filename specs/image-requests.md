# Image requests

A request for the survey images of one position, sent to the image worker through Pub/Sub
(ADR 0006). The worker makes the images described in `specs/sky-images.md`.

Who publishes:
- **The photometry worker**, for each star it prepares for the first time or whose comparison stars
  change (backend ADR 0008). Frame: the star file's `frameArcmin` (30).
- **The lookup service**, for every lookup answered from outside the catalog: OpenNGC, its store
  of earlier answers, or SIMBAD and NED. Frame: the answer's `frameArcmin`. Each object once per
  instance; the worker skips images that already exist.

## Topic and subscriptions

| Name | Kind | Settings |
|---|---|---|
| `sky-image-requests` | topic | publishers: `photometry-worker`, `lookup-service` |
| `sky-image-worker-push` | push subscription on `sky-image-requests` | endpoint `https://<worker>/v1/image-requests`; OIDC token for `sky-image-pusher`; ack deadline 600 s; retry backoff 10–600 s; dead letter after 20 attempts |
| `sky-image-requests-dead` | topic | receives requests that failed 20 times |
| `sky-image-requests-dead-pull` | pull subscription on `sky-image-requests-dead` | retention 7 days |

## Message

The message's `data` is UTF-8 JSON:

```json
{
  "version": 1,
  "raDegrees": 30.2441,
  "decDegrees": 0.0067,
  "frameArcmin": 24,
  "name": "UGC 1810",
  "requestedBy": "lookup"
}
```

| Field | Meaning |
|---|---|
| `version` | `1`. A worker refuses other versions and acknowledges them, so they are not retried. |
| `raDegrees`, `decDegrees` | J2000 position, as the lookup answered it. Paths are written from it exactly as `specs/sky-images.md` says. |
| `frameArcmin` | The frame, 3 to 300, as in the lookup's answer and `specs/catalog-v2.md`. |
| `name` | For logs only. |
| `requestedBy` | For logs only: `photometry` from the photometry worker, `lookup` from the lookup service, `campaigns` from the Publish campaigns workflow asking again for a campaign star's missing images, `replay` when the owner publishes one again. |

Attribute `imagePath`: the hero's path (`dss2color/hero/<frame>arcmin/<ra>_<dec>.jpg`), so logs
and the dead-letter subscription show which object a request is for without decoding `data`.

## What the worker does

For each request, in this order: hero and thumbnail, then the 5° field, then the 10° field.
For each image:
1. If the bucket has it, skip it. The worker asks the Cloud Storage JSON API for the object, which
   needs no credentials (the bucket is public) and is not served from the edge cache.
2. Make it from hips2fits with the same parameters and checks as the Sky images workflow.
3. Upload it with `ifGenerationMatch=0` (only if absent) and
   `Cache-Control: public, max-age=31536000, immutable`. A 412 (already there) counts as success.

## Responses

| The worker answers | When | Pub/Sub then |
|---|---|---|
| `204` | All four images exist (made now or before) | removes the request |
| `204` | The survey does not cover an image's field (the same check as the workflow's "survey gap"). The other images are made; the gap is logged as a warning. A retry would not change it. | removes the request |
| `204` | The request can never succeed: unreadable, an unknown `version`, a position outside the sky, a frame outside 3–300. Logged as an error. | removes the request |
| `500` | An image could not be made or uploaded (hips2fits 5xx, a timeout, a failed check, a storage error) | retries with backoff; after 20 attempts, dead letter |

Images made before a failure stay in the bucket. The retry finds them and makes only the rest.

## Pace

The worker runs at most one instance. It accepts up to 4 requests at once, so Pub/Sub's pushes wait
instead of being refused. But it makes them one at a time, so CDS gets one cut-out request at a
time, 2 seconds apart, as from the Sky images workflow. A request takes about 35 seconds when all
four images are new.

## Replaying dead letters

Read them with
`gcloud pubsub subscriptions pull sky-image-requests-dead-pull --limit 10`. Publish one back to
`sky-image-requests`, with `requestedBy` set to `replay`, to try again.
