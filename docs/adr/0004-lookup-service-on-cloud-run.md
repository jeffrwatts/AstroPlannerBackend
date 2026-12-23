# 0004. Lookup service on Cloud Run

- **Status:** Proposed
- **Date:** 2026-12-22

## Context

The app needs to find objects outside its catalog by name (AstroPlanner issue #64, phase 2),
using the resolver chain of ADR 0003. Lookups are rare and bursty: most of the time nobody is
looking anything up. The service must not become a way to run up costs or to flood the outside
services it asks, and it holds no personal data.

## Decision

- **Cloud Run** service `lookup` in `astroplanner-backend`, region us-west1, built from
  `service/Dockerfile` and deployed by `.github/workflows/deploy-service.yml` from `main` only.
  - Scales to zero, so it costs nothing while idle; at most 2 instances, 20 requests each, 1 CPU,
    512 MiB, 30 s per request. These bound the bill whatever the traffic.
  - Runs as `lookup-service`, which may read and write Firestore and nothing else. Deploys use
    `backend-deployer` through Workload Identity Federation; no keys exist.
- **Firestore** (Native mode, us-west1) holds earlier answers in `resolvedNames`, so each name
  goes to an outside service once for everyone. "Not found" is kept for 24 hours; outages are
  never kept. Clients can't reach Firestore; only the service's account can.
- **Order of answers:** the app's catalog (in memory, refreshed every 6 hours), then Firestore,
  then the outside sources.
- **Protections**, in the order a request meets them:
  1. **Firebase App Check** (`X-Firebase-AppCheck`), verified as a JWT against Firebase's
     published keys. `APP_CHECK_MODE` is `off`, `monitor` (check and log) or `enforce` (refuse
     without a valid token). It stays `off` until the app sends tokens, then goes through
     `monitor` to `enforce`.
  2. **Limits** per install (30 an hour, from a random install ID the app creates) and per
     network address (120 an hour, from the last `X-Forwarded-For` entry, which Cloud Run adds
     and a caller can't forge), with `429` and `Retry-After`.
  3. **Name validation** (ADR 0003).
  4. A **global limit** on outside lookups (20 a minute) and a **kill switch**
     (`OUTSIDE_LOOKUPS=off`), with which only the catalog and Firestore answer.
  Limits are counted in memory per instance: no addresses or install IDs are stored.
- **Private until App Check:** first deployed without unauthenticated access. The app sends App
  Check tokens from AstroPlanner PR #70 (its ADR 0025). Rollout: `APP_CHECK_MODE=monitor`, which
  logs every outcome; then the owner grants `allUsers` the invoker role once (deploys leave the
  service's IAM policy alone); then `enforce` once the logs show valid tokens from the Play build (both done 2026-12-22: valid
  tokens logged from the Play build, versionCode 152, and from a debug build).
- The API is specified in `specs/openapi.yaml`, versioned `/v1`.

## Consequences

- The first lookup of a name takes up to a few seconds (outside sources); later lookups of it,
  from anyone, take a Firestore read.
- A cold start after idle adds about a second or two to the first request. Acceptable for an
  occasional lookup; `min-instances` stays 0.
- Changing a limit or the kill switch is an environment change on the service
  (`gcloud run services update lookup --update-env-vars ...`), with no rebuild.
- Per-instance limits are approximate (up to twice the figure with 2 instances); precise
  limits would need shared state, which this traffic does not justify.
- To add once the service is public: a Cloud Run spend cap, and a budget action that turns
  outside lookups off.
