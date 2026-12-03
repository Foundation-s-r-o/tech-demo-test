#!/usr/bin/env bash
# Rolls production back to the previous release (TASKS.md task 56): after a healthy deploy, the
# staging slot holds the previous package, so a second swap restores it. The script swaps only when
# staging holds the release that deploy.sh recorded in ROLLBACK_READY, that release differs from
# production, and staging is healthy. It refuses after a failed deploy, after a first deploy, and
# after a rollback. The database stays as it is: the previous release must work on the current
# schema (expand/contract migrations). For any other release, deploy its package with deploy.sh.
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

setting() {
  az webapp config appsettings list --resource-group "$rg" --name "$app" ${2:+--slot "$2"} \
    --query "[?name=='$1'].value | [0]" -o tsv
}

echo "=== Rollback of $env_name started $(date -u +%FT%TZ) ==="
expected="$(setting ROLLBACK_READY staging)"
staging_version="$(setting RELEASE_VERSION staging)"
production_version="$(setting RELEASE_VERSION)"
if [[ -z "$expected" || "$staging_version" != "$expected" || "$staging_version" == "$production_version" ]]; then
  echo "ERROR: the staging slot holds no verified previous release (ROLLBACK_READY='$expected'," \
    "staging='$staging_version', production='$production_version'). Deploy the wanted release" \
    "package with deploy.sh instead." >&2
  exit 1
fi
staging_host="$(az webapp show --resource-group "$rg" --name "$app" --slot staging --query defaultHostName -o tsv)"
if ! curl -sf --max-time 10 "https://${staging_host}/actuator/health" | grep -q '"status":"UP"'; then
  echo "ERROR: the staging slot ($staging_version) is not healthy; no swap." >&2
  exit 1
fi

echo "Swapping $staging_version into production (now $production_version)"
az webapp deployment slot swap --resource-group "$rg" --name "$app" --slot staging --target-slot production
# Staging now holds the release that failed; it must never return through a rollback.
az webapp config appsettings delete --resource-group "$rg" --name "$app" --slot staging \
  --setting-names ROLLBACK_READY --output none
until curl -sf --max-time 10 "$public_url/actuator/health" | grep -q '"status":"UP"'; do
  if (( SECONDS > deadline )); then
    echo "ERROR: production not healthy after the rollback" >&2
    exit 1
  fi
  sleep 10
done
echo "=== Rollback done: production runs $staging_version. Staging holds $production_version; a second rollback is refused. ==="
