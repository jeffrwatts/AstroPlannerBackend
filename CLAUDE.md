# AstroPlannerBackend

The backend for AstroPlanner, an astronomy observing planner for Android and iOS
(jeffrwatts/AstroPlanner). Design and phases: AstroPlanner issue #64.

Today it holds these parts: the **sky image job** (`:sky-images`), which makes survey images of the
sky for the app's field-of-view preview and uploads them to a Cloud Storage bucket; and the
**name resolver** (`:resolver`), a library that turns a typed name into an object through a chain
of sources (ADR 0003); and the **lookup service** (`:service`), the Ktor API on Cloud Run that
the app calls (ADR 0004, `specs/openapi.yaml`); its image also runs as the private photometry worker
that prepares variable stars from a Cloud Tasks queue (ADR 0008), and as the private sky-image
worker that makes an object's images from a Pub/Sub push subscription (ADR 0006).

## Rules

The app repository's `CLAUDE.md` applies here too, in particular:

- **Documentation rule (strict):** all documentation, comments, commit messages and PR text stand
  on their own as engineering documentation for this project. Never mention interviews, job
  searching, employment, portfolios, or study material as motivation.
- **Agents never push to `main`;** every change lands through a pull request.
- **Human review** for every new architectural element (a new module, service, workflow, cloud
  resource or data format) and anything under `.github/`. Architecture PRs include the
  best-practice mapping from the PR template, and significant decisions get an ADR in `docs/adr/`.
- **Credentials:** Google Cloud is reached only through Workload Identity Federation from
  workflows on `main`. No keys are created, committed or printed.
- **Licensing:** sky images are DSS data under CC BY-NC-SA 4.0 (ADR 0002). Keep the attribution
  with the images and in the app.

## Contracts with the app

- `specs/sky-images.md` defines image paths. The app builds the same paths, so a change to the
  rule is a change to both repositories, and the test vectors in the spec must pass in both.

## Working style

Small, reviewable steps; the boring, well-documented option unless an ADR justifies otherwise.
Explain non-obvious decisions in the PR description rather than in long code comments.
