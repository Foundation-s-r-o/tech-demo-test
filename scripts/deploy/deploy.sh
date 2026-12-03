#!/usr/bin/env bash
# Deploys a release package to the Azure reference environment (TASKS.md task 56, infra/azure).
# Steps: verify the SHA-256 checksum, deploy to the staging slot, wait for its health check, swap
# staging and production, check production through the public URL. The database is never rolled
# back; migrations must stay compatible with the previous release (expand, then contract).
#
# Rollback bookkeeping, used by rollback.sh:
#   RELEASE_VERSION  normal app setting, so it moves with the package on a swap.
#   ROLLBACK_READY   slot setting of the staging slot (it stays in the slot). It names the release
#                    that a rollback may promote. deploy.sh clears it before it changes staging and
#                    sets it only after a healthy swap, so a failed deploy leaves no rollback target.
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
version="$(basename "$jar" .jar)"; version="${version#tech-demo-}"
[[ "$version" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "ERROR: expected tech-demo-vX.Y.Z.jar, got $(basename "$jar")" >&2; exit 2; }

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

# From here, staging no longer holds a release that a rollback may promote.
az webapp config appsettings delete --resource-group "$rg" --name "$app" --slot staging \
  --setting-names ROLLBACK_READY --output none
az webapp config appsettings set --resource-group "$rg" --name "$app" --slot staging \
  --settings "RELEASE_VERSION=$version" --output none
az webapp deploy --resource-group "$rg" --name "$app" --slot staging \
  --type jar --src-path "$jar" --clean true --restart true
staging_host="$(az webapp show --resource-group "$rg" --name "$app" --slot staging --query defaultHostName -o tsv)"
wait_healthy "https://${staging_host}"

az webapp deployment slot swap --resource-group "$rg" --name "$app" --slot staging --target-slot production
if ! wait_healthy "$public_url"; then
  echo "Production is not healthy after the swap. Roll back: scripts/deploy/rollback.sh $env_name $public_url" >&2
  exit 1
fi
previous="$(az webapp config appsettings list --resource-group "$rg" --name "$app" --slot staging \
  --query "[?name=='RELEASE_VERSION'].value | [0]" -o tsv)"
if [[ -n "$previous" && "$previous" != "$version" ]]; then
  az webapp config appsettings set --resource-group "$rg" --name "$app" --slot staging \
    --slot-settings "ROLLBACK_READY=$previous" --output none
  echo "=== Deploy of $version done. $previous stays in the staging slot for a rollback. ==="
else
  echo "=== Deploy of $version done. No previous release is available for a rollback. ==="
fi
