#!/usr/bin/env bash
# One-time Google Cloud setup for the sky-image worker (ADR 0006, specs/image-requests.md), run by the
# owner in Cloud Shell before the first deploy of the worker:
#   bash <(curl -fsSL https://raw.githubusercontent.com/jeffrwatts/AstroPlannerBackend/main/ops/setup-sky-image-worker.sh)
# Safe to run again: anything that already exists is left as it is, and the subscription's settings
# are set again.
set -uo pipefail

PROJECT=astroplanner-backend
PROJECT_NUMBER=662528039437
REGION=us-west1
BUCKET=astroplanner-sky-images
TOPIC=sky-image-requests
DEAD_TOPIC=sky-image-requests-dead
PUSH_SUB=sky-image-worker-push
DEAD_SUB=sky-image-requests-dead-pull
# Cloud Run's URL for the service, known before its first deploy.
WORKER_URL=https://sky-image-worker-$PROJECT_NUMBER.$REGION.run.app
DEPLOY_SA=backend-deployer@$PROJECT.iam.gserviceaccount.com
WORKER_SA=sky-image-worker@$PROJECT.iam.gserviceaccount.com
PUSHER_SA=sky-image-pusher@$PROJECT.iam.gserviceaccount.com
PHOTOMETRY_SA=photometry-worker@$PROJECT.iam.gserviceaccount.com
LOOKUP_SA=lookup-service@$PROJECT.iam.gserviceaccount.com
JOB_SA=sky-image-job@$PROJECT.iam.gserviceaccount.com
PUBSUB_AGENT=service-$PROJECT_NUMBER@gcp-sa-pubsub.iam.gserviceaccount.com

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

step "Enable Pub/Sub"
gcloud services enable pubsub.googleapis.com || FAILED=1

step "Topics: $TOPIC, and $DEAD_TOPIC for requests that failed 20 times"
create gcloud pubsub topics create "$TOPIC"
create gcloud pubsub topics create "$DEAD_TOPIC"

step "Dead letters kept 7 days in $DEAD_SUB"
create gcloud pubsub subscriptions create "$DEAD_SUB" --topic="$DEAD_TOPIC" --message-retention-duration=7d

step "Service account the worker runs as: creates sky images only"
create gcloud iam service-accounts create sky-image-worker --display-name="Sky-image worker"
sleep 5
# Create only (no overwrite, no delete), and only under dss2color/ (needs uniform bucket-level access).
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" --member="serviceAccount:$WORKER_SA" --role=roles/storage.objectCreator \
  --condition="title=sky-image-files,expression=resource.name.startsWith(\"projects/_/buckets/$BUCKET/objects/dss2color/\")" \
  --quiet >/dev/null && echo "may create objects under dss2color/ only" || FAILED=1

step "Service account the push subscription signs as: may call the private worker"
create gcloud iam service-accounts create sky-image-pusher --display-name="Sky-image request pusher"
sleep 5
# Project-wide invoker, as for aavso-tasks: a grant on the worker alone would have to wait for its first deploy.
gcloud projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$PUSHER_SA" --role=roles/run.invoker --condition=None --quiet >/dev/null && echo "may invoke Cloud Run services" || FAILED=1
# Pub/Sub mints the push's OIDC tokens as sky-image-pusher (needed in projects made before April 2021; harmless after).
gcloud iam service-accounts add-iam-policy-binding "$PUSHER_SA" --member="serviceAccount:$PUBSUB_AGENT" --role=roles/iam.serviceAccountTokenCreator --quiet >/dev/null && echo "Pub/Sub may sign tokens as sky-image-pusher" || FAILED=1

# 20 attempts with backoff up to 10 minutes: a burst of requests (a day's campaign stars) waits for the
# one worker instead of running out of attempts while it is busy.
step "Push subscription $PUSH_SUB: to the worker, 10 minutes a request, retries 10 s to 10 min, dead letter after 20"
SUB_SETTINGS=(--push-endpoint="$WORKER_URL/v1/image-requests" --push-auth-service-account="$PUSHER_SA" --push-auth-token-audience="$WORKER_URL"
  --ack-deadline=600 --min-retry-delay=10s --max-retry-delay=600s --dead-letter-topic="$DEAD_TOPIC" --max-delivery-attempts=20)
create gcloud pubsub subscriptions create "$PUSH_SUB" --topic="$TOPIC" "${SUB_SETTINGS[@]}"
gcloud pubsub subscriptions update "$PUSH_SUB" "${SUB_SETTINGS[@]}" --quiet >/dev/null && echo "settings applied" || FAILED=1

step "Pub/Sub may move failed requests to $DEAD_TOPIC"
gcloud pubsub topics add-iam-policy-binding "$DEAD_TOPIC" --member="serviceAccount:$PUBSUB_AGENT" --role=roles/pubsub.publisher --quiet >/dev/null && echo "may publish dead letters" || FAILED=1
gcloud pubsub subscriptions add-iam-policy-binding "$PUSH_SUB" --member="serviceAccount:$PUBSUB_AGENT" --role=roles/pubsub.subscriber --quiet >/dev/null && echo "may take them from $PUSH_SUB" || FAILED=1

step "The photometry worker, the lookup service and the campaigns workflow may ask for images"
gcloud pubsub topics add-iam-policy-binding "$TOPIC" --member="serviceAccount:$PHOTOMETRY_SA" --role=roles/pubsub.publisher --quiet >/dev/null && echo "photometry-worker may publish to $TOPIC" || FAILED=1
gcloud pubsub topics add-iam-policy-binding "$TOPIC" --member="serviceAccount:$LOOKUP_SA" --role=roles/pubsub.publisher --quiet >/dev/null && echo "lookup-service may publish to $TOPIC" || FAILED=1
# The Publish campaigns workflow, as sky-image-job: asks again for campaign stars whose images are missing.
gcloud pubsub topics add-iam-policy-binding "$TOPIC" --member="serviceAccount:$JOB_SA" --role=roles/pubsub.publisher --quiet >/dev/null && echo "sky-image-job may publish to $TOPIC" || FAILED=1

step "GitHub deploys may deploy the worker as sky-image-worker"
gcloud iam service-accounts add-iam-policy-binding "$WORKER_SA" --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser --quiet >/dev/null && echo "may deploy as sky-image-worker" || FAILED=1

echo
if [ "$FAILED" = 0 ]; then echo "SETUP COMPLETE"; else echo "SOME STEPS FAILED: see the messages above"; fi
