#!/usr/bin/env bash
# Queues every star in photometry/data/seed-stars.csv for preparation (app ADR 0032, phase 1), through
# the same Cloud Tasks queue the lookup service uses, so AAVSO is still asked at most once every 20 s.
# The worker skips a star whose file is still fresh, and requests survey images for each new one.
#
# Run by the project owner in Cloud Shell, from the repository root: bash ops/seed-stars.sh
# Creating a task signed as aavso-tasks needs permission to act as that account (the owner has it).
set -euo pipefail

PROJECT=astroplanner-backend
REGION=us-west1
QUEUE=aavso-chart-requests
WORKER_URL=https://photometry-worker-662528039437.us-west1.run.app
TASKS_SA=aavso-tasks@$PROJECT.iam.gserviceaccount.com
# Task names can't be reused for a while after a task runs; a dated suffix keeps a rerun on another day possible.
SUFFIX=seed-$(date -u +%Y%m%d)

grep -v '^#' photometry/data/seed-stars.csv | while IFS=';' read -r id name; do
  [ -z "$id" ] && continue
  if gcloud tasks create-http-task "$id-$SUFFIX" --project="$PROJECT" --location="$REGION" --queue="$QUEUE" \
      --url="$WORKER_URL/tasks/prepare-star" --method=POST \
      --header="Content-Type: application/json" --body-content="{\"id\":\"$id\"}" \
      --oidc-service-account-email="$TASKS_SA" --oidc-token-audience="$WORKER_URL" >/dev/null 2>&1; then
    echo "queued $id ($name)"
  else
    echo "not queued $id ($name): already queued today, or see: gcloud tasks list --queue=$QUEUE --location=$REGION"
  fi
done
echo "The queue runs one star every 20 s or more; follow progress with:"
echo "  gcloud logging read 'resource.labels.service_name=\"photometry-worker\"' --project=$PROJECT --freshness=1h --format='value(textPayload)' | grep comparison"
