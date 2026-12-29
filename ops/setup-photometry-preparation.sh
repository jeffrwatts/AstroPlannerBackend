#!/usr/bin/env bash
# One-time Google Cloud setup for preparing variable stars on demand (backend ADR 0008), run by the
# owner in Cloud Shell before the first deploy of the photometry worker:
#   bash <(curl -fsSL https://raw.githubusercontent.com/jeffrwatts/AstroPlannerBackend/main/ops/setup-photometry-preparation.sh)
# Safe to run again: anything that already exists is left as it is, and the queue's settings are
# set again.
set -uo pipefail

PROJECT=astroplanner-backend
REGION=us-west1
BUCKET=astroplanner-sky-images
QUEUE=aavso-chart-requests
DEPLOY_SA=backend-deployer@$PROJECT.iam.gserviceaccount.com
WORKER_SA=photometry-worker@$PROJECT.iam.gserviceaccount.com
TASKS_SA=aavso-tasks@$PROJECT.iam.gserviceaccount.com
LOOKUP_SA=lookup-service@$PROJECT.iam.gserviceaccount.com
# The identity of the publish workflows (GitHub variable GCP_SERVICE_ACCOUNT).
PUBLISH_SA=sky-image-job@$PROJECT.iam.gserviceaccount.com

if [ -z "$(gcloud config get-value account 2>/dev/null)" ]; then
  echo "Cloud Shell is not signed in. Run: gcloud auth login   then run this script again."
  exit 1
fi
gcloud config set project "$PROJECT" --quiet

step() { echo; echo "== $1"; }
create() {
  local out
  if out=$("$@" 2>&1); then echo "created"; elif grep -qiE "already exists|ALREADY_EXISTS" <<<"$out"; then echo "already there"; else echo "$out"; FAILED=1; fi
}
FAILED=0

step "Enable Cloud Tasks"
gcloud services enable cloudtasks.googleapis.com || FAILED=1

step "Queue $QUEUE: one task at a time, at most one every 20 seconds (AAVSO's spacing)"
# --max-attempts is PREPARE_MAX_ATTEMPTS in the service (Application.kt): change both together.
QUEUE_SETTINGS=(--max-concurrent-dispatches=1 --max-dispatches-per-second=0.05 --max-attempts=6 --min-backoff=60s --max-backoff=3600s)
create gcloud tasks queues create "$QUEUE" --location="$REGION" "${QUEUE_SETTINGS[@]}"
gcloud tasks queues update "$QUEUE" --location="$REGION" "${QUEUE_SETTINGS[@]}" --quiet >/dev/null && echo "settings applied" || FAILED=1

step "Service account the worker runs as: writes star files only"
create gcloud iam service-accounts create photometry-worker --display-name="Photometry worker"
sleep 5
# Object read and write limited to the two prefixes the worker owns (needs uniform bucket-level access).
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" --member="serviceAccount:$WORKER_SA" --role=roles/storage.objectUser \
  --condition="title=photometry-star-files,expression=resource.name.startsWith(\"projects/_/buckets/$BUCKET/objects/photometry/v1/stars/\") || resource.name.startsWith(\"projects/_/buckets/$BUCKET/objects/photometry/raw/\")" \
  --quiet >/dev/null && echo "may write photometry/v1/stars/ and photometry/raw/ only" || FAILED=1

step "Service account the tasks are signed as: may call the private worker"
create gcloud iam service-accounts create aavso-tasks --display-name="AAVSO chart tasks"
sleep 5
# Project-wide invoker: the only other Cloud Run service is the lookup service, which is public anyway.
# A grant on the worker alone would have to wait for its first deploy.
gcloud projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$TASKS_SA" --role=roles/run.invoker --condition=None --quiet >/dev/null && echo "may invoke Cloud Run services" || FAILED=1

step "The lookup service may queue tasks signed as aavso-tasks (its prepare route, app ADR 0033)"
gcloud tasks queues add-iam-policy-binding "$QUEUE" --location="$REGION" --member="serviceAccount:$LOOKUP_SA" --role=roles/cloudtasks.enqueuer --quiet >/dev/null && echo "may add tasks to $QUEUE" || FAILED=1
gcloud iam service-accounts add-iam-policy-binding "$TASKS_SA" --member="serviceAccount:$LOOKUP_SA" --role=roles/iam.serviceAccountUser --quiet >/dev/null && echo "may sign tasks as aavso-tasks" || FAILED=1

step "The Publish campaigns workflow may queue campaign stars, signed as aavso-tasks (backend ADR 0010)"
gcloud tasks queues add-iam-policy-binding "$QUEUE" --location="$REGION" --member="serviceAccount:$PUBLISH_SA" --role=roles/cloudtasks.enqueuer --quiet >/dev/null && echo "may add tasks to $QUEUE" || FAILED=1
gcloud iam service-accounts add-iam-policy-binding "$TASKS_SA" --member="serviceAccount:$PUBLISH_SA" --role=roles/iam.serviceAccountUser --quiet >/dev/null && echo "may sign tasks as aavso-tasks" || FAILED=1

step "GitHub deploys may deploy the worker as photometry-worker"
gcloud iam service-accounts add-iam-policy-binding "$WORKER_SA" --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser --quiet >/dev/null && echo "may deploy as photometry-worker" || FAILED=1

echo
if [ "$FAILED" = 0 ]; then echo "SETUP COMPLETE"; else echo "SOME STEPS FAILED: see the messages above"; fi
