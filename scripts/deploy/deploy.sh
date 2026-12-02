#!/usr/bin/env bash
# Deploys a release package to the Azure reference environment (TASKS.md task 56, infra/azure).
# Steps: verify the SHA-256 checksum, deploy to the staging slot, wait for its health check, swap
# staging and production, check production through the public URL. The database is never rolled
# back; migrations must stay compatible with the previous release (expand, then contract).
#
# Prerequisites: Azure CLI logged in with deploy rights; the runner IP in deploy_ip_ranges.
# Usage: scripts/deploy/deploy.sh <env> <path/tech-demo-vX.Y.Z.jar> <public-url>
#   env         test | uat | prod
#   public-url  for example https://registry.example.sk
# Optional: NAME_PREFIX (default techdemo), HEALTH_TIMEOUT_S (default 300).
set -euo pipefail

if [[ $# -ne 3 ]]; then
  echo "Usage: $0 <env> <jar> <public-url>" >&2
  exit 2
fi
env_name="$1"; jar="$2"; public_url="${3%/}"
prefix="${NAME_PREFIX:-techdemo}"
rg="rg-${prefix}-${env_name}"; app="app-${prefix}-${env_name}"
timeout_s="${HEALTH_TIMEOUT_S:-300}"

wait_healthy() {
  local url="$1" deadline=$((SECONDS + timeout_s))
  until curl -sf --max-time 10 "$url/actuator/health" | grep -q '"status":"UP"'; do
    if (( SECONDS > deadline )); then
      echo "ERROR: $url not healthy after ${timeout_s} s" >&2
      return 1
    fi
    sleep 10
  done
  echo "Healthy: $url"
}

echo "=== Deploy $(basename "$jar") to $env_name started $(date -u +%FT%TZ) ==="
[[ -f "$jar" && -f "$jar.sha256" ]] || { echo "ERROR: $jar or $jar.sha256 missing" >&2; exit 2; }
(cd "$(dirname "$jar")" && shasum -a 256 -c "$(basename "$jar").sha256")

az webapp deploy --resource-group "$rg" --name "$app" --slot staging \
  --type jar --src-path "$jar" --clean true --restart true
staging_host="$(az webapp show --resource-group "$rg" --name "$app" --slot staging --query defaultHostName -o tsv)"
wait_healthy "https://${staging_host}"

az webapp deployment slot swap --resource-group "$rg" --name "$app" --slot staging --target-slot production
if ! wait_healthy "$public_url"; then
  echo "Production is not healthy after the swap. Roll back: scripts/deploy/rollback.sh $env_name $public_url" >&2
  exit 1
fi
echo "=== Deploy done. The previous release stays in the staging slot for a rollback. ==="
