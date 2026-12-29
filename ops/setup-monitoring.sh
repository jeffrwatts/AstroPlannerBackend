#!/usr/bin/env bash
# One-time Google Cloud setup for the backend's alerts, run by the owner in Cloud Shell, with the
# address the alerts go to (it is stored in Cloud Monitoring, not in this repository):
#   bash <(curl -fsSL https://raw.githubusercontent.com/jeffrwatts/AstroPlannerBackend/main/ops/setup-monitoring.sh) you@example.com
# Safe to run again: the email channel is reused and the alert's settings are set again.
#
# Alert: the photometry worker gave up on a star. Cloud Tasks drops a task after the queue's last
# attempt without a word, so the worker logs "gave up after N attempts" (Application.kt), and this
# alert emails at most once an hour while that keeps happening. Someone adding that star sees it
# never finish preparing (the app reports photometry.preparation / slow to Sentry).
set -uo pipefail

PROJECT=astroplanner-backend
EMAIL=${1:-}
POLICY_NAME="Photometry worker gave up on a star"

if [ -z "$EMAIL" ]; then
  echo "Give the address alerts go to: bash setup-monitoring.sh you@example.com"
  exit 1
fi
if [ -z "$(gcloud config get-value account 2>/dev/null)" ]; then
  echo "Cloud Shell is not signed in. Run: gcloud auth login   then run this script again."
  exit 1
fi
gcloud config set project "$PROJECT" --quiet
FAILED=0
step() { echo; echo "== $1"; }

step "Enable Cloud Monitoring"
gcloud services enable monitoring.googleapis.com || FAILED=1

step "Email channel"
CHANNEL=$(gcloud beta monitoring channels list --filter="type=\"email\" AND labels.email_address=\"$EMAIL\"" --format="value(name)" 2>/dev/null | head -n 1)
if [ -n "$CHANNEL" ]; then
  echo "already there"
else
  CHANNEL=$(gcloud beta monitoring channels create --display-name="AstroPlanner backend alerts" --type=email \
    --channel-labels=email_address="$EMAIL" --format="value(name)") && echo "created" || FAILED=1
fi

step "Alert: $POLICY_NAME"
POLICY=$(mktemp)
cat > "$POLICY" <<JSON
{
  "displayName": "$POLICY_NAME",
  "combiner": "OR",
  "conditions": [{
    "displayName": "Worker log: gave up after the last attempt",
    "conditionMatchedLog": {
      "filter": "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"photometry-worker\" AND textPayload:\"gave up after\""
    }
  }],
  "alertStrategy": {
    "notificationRateLimit": { "period": "3600s" },
    "autoClose": "604800s"
  },
  "documentation": {
    "mimeType": "text/markdown",
    "content": "The photometry worker could not prepare a variable star after every attempt the queue allows, so the task was dropped. The log line names the star and the last error. Usual causes: AAVSO VSP down or refusing requests, or the bucket refusing a write. Look at the worker's logs, then queue the star again (ops/seed-stars.sh) once the cause is fixed. See backend ADR 0008."
  },
  "notificationChannels": ["$CHANNEL"]
}
JSON
EXISTING=$(gcloud alpha monitoring policies list --filter="displayName=\"$POLICY_NAME\"" --format="value(name)" 2>/dev/null | head -n 1)
if [ -n "$EXISTING" ]; then
  gcloud alpha monitoring policies update "$EXISTING" --policy-from-file="$POLICY" --quiet >/dev/null && echo "settings applied" || FAILED=1
else
  gcloud alpha monitoring policies create --policy-from-file="$POLICY" --quiet >/dev/null && echo "created" || FAILED=1
fi
rm -f "$POLICY"

echo
if [ "$FAILED" = 0 ]; then echo "SETUP COMPLETE"; else echo "SOME STEPS FAILED: see the messages above"; fi
