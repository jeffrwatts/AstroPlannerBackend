#!/usr/bin/env bash
# One-time Google Cloud setup for the lookup service (ADR 0004), run by the owner in Cloud Shell:
#   bash <(curl -fsSL https://raw.githubusercontent.com/jeffrwatts/AstroPlannerBackend/main/ops/setup-lookup-service.sh)
# Safe to run again: anything that already exists is left as it is.
set -uo pipefail

PROJECT=astroplanner-backend
REGION=us-west1
POOL=projects/662528039437/locations/global/workloadIdentityPools/github
REPO=jeffrwatts/AstroPlannerBackend
RUN_SA=lookup-service@$PROJECT.iam.gserviceaccount.com
DEPLOY_SA=backend-deployer@$PROJECT.iam.gserviceaccount.com

if [ -z "$(gcloud config get-value account 2>/dev/null)" ]; then
  echo "Cloud Shell is not signed in. Run: gcloud auth login   then run this script again."
  exit 1
fi
gcloud config set project "$PROJECT" --quiet

step() { echo; echo "== $1"; }
# Runs a create command; "already exists" counts as done.
create() {
  local out
  if out=$("$@" 2>&1); then echo "created"; elif grep -qiE "already exists|ALREADY_EXISTS" <<<"$out"; then echo "already there"; else echo "$out"; FAILED=1; fi
}
FAILED=0

step "Enable Cloud Run, Artifact Registry and Firestore"
gcloud services enable run.googleapis.com artifactregistry.googleapis.com firestore.googleapis.com || FAILED=1

step "Firestore database (Native mode, $REGION)"
create gcloud firestore databases create --location="$REGION" --type=firestore-native

step "Artifact Registry repository for the service's images"
create gcloud artifacts repositories create backend --repository-format=docker --location="$REGION"

step "Service account the service runs as (Firestore only)"
create gcloud iam service-accounts create lookup-service --display-name="Lookup service"
sleep 5
gcloud projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$RUN_SA" --role=roles/datastore.user --condition=None --quiet >/dev/null && echo "Firestore access granted" || FAILED=1

step "Service account GitHub deploys with (no keys)"
create gcloud iam service-accounts create backend-deployer --display-name="Backend deploys from GitHub"
sleep 5
gcloud projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$DEPLOY_SA" --role=roles/run.developer --condition=None --quiet >/dev/null && echo "may deploy Cloud Run services" || FAILED=1
gcloud artifacts repositories add-iam-policy-binding backend --location="$REGION" --member="serviceAccount:$DEPLOY_SA" --role=roles/artifactregistry.writer --quiet >/dev/null && echo "may push images" || FAILED=1
gcloud iam service-accounts add-iam-policy-binding "$RUN_SA" --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser --quiet >/dev/null && echo "may deploy as lookup-service" || FAILED=1
gcloud iam service-accounts add-iam-policy-binding "$DEPLOY_SA" --member="principalSet://iam.googleapis.com/$POOL/attribute.repository/$REPO" --role=roles/iam.workloadIdentityUser --quiet >/dev/null && echo "usable by $REPO workflows only" || FAILED=1

echo
if [ "$FAILED" = 0 ]; then echo "SETUP COMPLETE"; else echo "SOME STEPS FAILED: see the messages above"; fi
