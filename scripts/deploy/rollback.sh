#!/usr/bin/env bash
# Rolls production back to the previous release (TASKS.md task 56): after a deploy, the staging slot
# holds the previous package, so a second swap restores it. The database stays as it is: the
# previous release must work on the current schema (expand/contract migrations). For an older
# release, deploy its package with deploy.sh instead.
#
# Usage: scripts/deploy/rollback.sh <env> <public-url>
# Optional: NAME_PREFIX (default techdemo), HEALTH_TIMEOUT_S (default 300).
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "Usage: $0 <env> <public-url>" >&2
  exit 2
fi
env_name="$1"; public_url="${2%/}"
prefix="${NAME_PREFIX:-techdemo}"
rg="rg-${prefix}-${env_name}"; app="app-${prefix}-${env_name}"
deadline=$((SECONDS + ${HEALTH_TIMEOUT_S:-300}))

echo "=== Rollback of $env_name started $(date -u +%FT%TZ) ==="
az webapp deployment slot swap --resource-group "$rg" --name "$app" --slot staging --target-slot production
until curl -sf --max-time 10 "$public_url/actuator/health" | grep -q '"status":"UP"'; do
  if (( SECONDS > deadline )); then
    echo "ERROR: production not healthy after the rollback" >&2
    exit 1
  fi
  sleep 10
done
echo "=== Rollback done: production runs the previous release. ==="
