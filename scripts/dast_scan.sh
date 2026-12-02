#!/usr/bin/env bash
# DAST: OWASP ZAP scan of the running API (TASKS.md task 54). Opt-in, not part of `mvnw verify`.
#
# Starts the API with the local,e2e profiles (in-memory H2) on port 8082, runs the ZAP plan
# scripts/dast/zap-plan.yaml against it, writes docs/zap/zap-report.{json,html} (git-ignored), and stops the API.
#
# ZAP: the local ZAP app (macOS /Applications/ZAP.app, or ZAP_CMD=/path/zap.sh), else the Docker
# image ZAP_IMAGE. Prerequisites: Java 21 for the API, jq, and ZAP or Docker.
#
# Usage:
#   scripts/dast_scan.sh                 # advisory: report HIGH alerts, exit 0
#   DAST_STRICT=1 scripts/dast_scan.sh   # blocking: exit 1 on any HIGH alert
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPORT_DIR="$ROOT/docs/zap"
API_URL="http://localhost:8082"
ZAP_IMAGE="${ZAP_IMAGE:-ghcr.io/zaproxy/zaproxy:2.17.0}"
API_LOG="$(mktemp -t dast-api.XXXXXX)"
API_PID=""

stop_api() {
  if [[ -n "$API_PID" ]] && kill -0 "$API_PID" 2>/dev/null; then
    kill "$API_PID" 2>/dev/null || true
    wait "$API_PID" 2>/dev/null || true
  fi
}
trap stop_api EXIT

echo "### DAST scan started"
command -v jq >/dev/null || { echo "ERROR: jq is required" >&2; exit 2; }
mkdir -p "$REPORT_DIR"
rm -f "$REPORT_DIR"/zap-report.json "$REPORT_DIR"/zap-report.html

echo "### Starting the API (local,e2e) on 8082"
(cd "$ROOT/api" && exec ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=local,e2e \
  -Dspring-boot.run.arguments=--server.port=8082) >"$API_LOG" 2>&1 &
API_PID=$!
for _ in $(seq 1 90); do
  if curl -sf "$API_URL/actuator/health" >/dev/null 2>&1; then break; fi
  if ! kill -0 "$API_PID" 2>/dev/null; then
    echo "ERROR: the API stopped during startup; log: $API_LOG" >&2; exit 2
  fi
  sleep 2
done
curl -sf "$API_URL/actuator/health" >/dev/null || { echo "ERROR: API not healthy after 180 s" >&2; exit 2; }

echo "### Running ZAP"
ZAP_LOCAL="${ZAP_CMD:-/Applications/ZAP.app/Contents/Java/zap.sh}"
if [[ -x "$ZAP_LOCAL" ]]; then
  TARGET_API="$API_URL" OPENAPI_FILE="$ROOT/ui/api-docs.json" REPORT_DIR="$REPORT_DIR" \
    "$ZAP_LOCAL" -cmd -autorun "$ROOT/scripts/dast/zap-plan.yaml" -port 8095
elif command -v docker >/dev/null; then
  # Host networking lets the container reach the API on localhost (Linux CI runner).
  docker run --rm --network host -u "$(id -u):$(id -g)" \
    -v "$ROOT:/zap/wrk:rw" \
    -e TARGET_API="$API_URL" -e OPENAPI_FILE=/zap/wrk/ui/api-docs.json -e REPORT_DIR=/zap/wrk/docs/zap \
    "$ZAP_IMAGE" zap.sh -cmd -autorun /zap/wrk/scripts/dast/zap-plan.yaml
else
  echo "ERROR: neither ZAP ($ZAP_LOCAL) nor Docker is available" >&2; exit 2
fi

REPORT="$REPORT_DIR/zap-report.json"
[[ -s "$REPORT" ]] || { echo "ERROR: ZAP wrote no report" >&2; exit 2; }
summary() { jq -r --arg r "$1" '[.site[]?.alerts[]? | select(.riskcode == $r)] | length' "$REPORT"; }
HIGH="$(summary 3)"; MEDIUM="$(summary 2)"; LOW="$(summary 1)"; INFO="$(summary 0)"
echo "ZAP alerts: high=$HIGH medium=$MEDIUM low=$LOW informational=$INFO (report: docs/zap/zap-report.html)"
jq -r '.site[]?.alerts[]? | select(.riskcode == "3" or .riskcode == "2") | "  [\(.riskdesc)] \(.name) (\(.count) instances)"' "$REPORT"

if [[ "$HIGH" -gt 0 && "${DAST_STRICT:-0}" == "1" ]]; then
  echo "### DAST scan FAILED: $HIGH high-risk alert type(s)"
  exit 1
fi
echo "### DAST scan completed"
