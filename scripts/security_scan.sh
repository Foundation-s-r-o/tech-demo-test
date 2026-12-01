#!/usr/bin/env bash
set -euo pipefail

# Usage: scripts/security_scan.sh [step ...]
# Steps: semgrep pins trivy npm-audit fossa sonar. Without arguments, all steps run.
# CI runs the steps that need no internal network or API key (see .github/workflows/security.yml).

export SEMGREP_SEND_METRICS=off

scan_tmp="${TMPDIR:-/tmp}/tech-demo-security-scan"
mkdir -p "$scan_tmp"
export SEMGREP_LOG_FILE="$scan_tmp/semgrep.log"
export SEMGREP_SETTINGS_FILE="$scan_tmp/settings.yml"
export SEMGREP_VERSION_CACHE_PATH="$scan_tmp/semgrep-version"

if [ -z "${SSL_CERT_FILE:-}" ] && [ -f /etc/ssl/cert.pem ]; then
  export SSL_CERT_FILE=/etc/ssl/cert.pem
fi

# Trivy pulls its vulnerability DB from a public OCI mirror. If the ambient
# Docker config references a credential helper that isn't installed (e.g.
# docker-credential-desktop when Docker Desktop is absent), the DB download
# FATAL-errors. Point Trivy at an empty Docker config so it does an anonymous
# pull from the public mirror instead of invoking the missing helper.
export DOCKER_CONFIG="$scan_tmp/docker-config"
mkdir -p "$DOCKER_CONFIG"

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

step_semgrep() {
  echo "### Semgrep (findings block)"
  # Without a local install, uvx runs Semgrep in a temporary environment.
  local semgrep_cmd=(semgrep)
  if ! command -v semgrep >/dev/null; then
    if ! command -v uvx >/dev/null; then
      echo "ERROR: semgrep (or uvx to run it) is required"
      exit 1
    fi
    semgrep_cmd=(uvx semgrep)
  fi
  "${semgrep_cmd[@]}" scan \
    --metrics off \
    --no-trace \
    --error \
    --config p/security-audit \
    --config p/secrets \
    --config p/owasp-top-ten \
    "$project_root"
}

step_pins() {
  echo "### Python requirement pins"
  # Trivy checks only exact "==" pins in requirements files. It skips ranges such as ">=".
  # Fail on an unpinned Python requirement, so that no dependency escapes the vulnerability scan.
  unpinned="$(git -C "$project_root" ls-files -- '*requirements*.txt' \
    | while read -r req; do
        grep -vE '^[[:space:]]*(#|$)' "$project_root/$req" \
          | grep -vE '^[A-Za-z0-9._-]+(\[[^]]*\])?==[^[:space:]]+' \
          | sed "s|^|$req: |" || true
      done)"
  if [ -n "$unpinned" ]; then
    echo "ERROR: unpinned Python requirements (Trivy cannot scan them):"
    echo "$unpinned"
    echo "Compile a pinned lockfile, for example: uv pip compile requirements.in -o requirements.txt"
    exit 1
  fi
}

step_trivy() {
  echo "### Trivy"
  if ! command -v trivy >/dev/null; then
    echo "ERROR: trivy is required"
    exit 1
  fi
  trivy fs \
    --scanners vuln,secret,misconfig \
    --severity HIGH,CRITICAL \
    --exit-code 1 \
    "$project_root"
}

step_npm_audit() {
  echo "### npm audit"
  (
    cd "$project_root/ui"
    npm audit --audit-level=high
  )
}

step_fossa() {
  echo "### FOSSA scan"
  # --- FOSSA -------------------------------------------------------------------------------------
  # FOSSA resolves dependencies independently of Trivy and npm audit. It found the db/ Python CVEs
  # that the other scanners missed. HIGH/CRITICAL vulnerabilities block. Licence policy findings
  # and outdated dependencies only warn: the licence policy reports false positives (ADR-0008).
  if ! command -v fossa >/dev/null || [ -z "${FOSSA_API_KEY:-}" ]; then
    echo "ERROR: FOSSA requires the fossa CLI and FOSSA_API_KEY."
    exit 1
  fi
  fossa_json="$scan_tmp/fossa-test.json"
  (cd "$project_root" && fossa analyze)
  # fossa test exits non-zero and prints an error whenever any issue exists. Its exit code and
  # stderr are therefore not the gate. The stderr goes to a log file for diagnosis.
  (cd "$project_root" && fossa test --format json >"$fossa_json" 2>"$scan_tmp/fossa-test.log") || true
  if ! jq -e '.issues | type == "array"' "$fossa_json" >/dev/null 2>&1; then
    echo "ERROR: fossa test returned no readable result. See $scan_tmp/fossa-test.log."
    exit 1
  fi
  jq -r '"FOSSA issues: \(.count) total", (.issues | group_by(.type)[] | "  \(.[0].type): \(length)")' "$fossa_json"
  fossa_blocking="$(jq -r '.issues[]
    | select(.type == "vulnerability" and ((.priorityString // "") | ascii_downcase | IN("high", "critical")))
    | "  \(.priorityString)\t\(.revisionId)\t\(.cve // "-")\tfixed in \(.fixedIn // "-")"' "$fossa_json")"
  if [ -n "$fossa_blocking" ]; then
    echo "ERROR: FOSSA reports HIGH/CRITICAL vulnerabilities:"
    echo "$fossa_blocking"
    exit 1
  fi
}

step_sonar() {
  echo "### SonarQube analysis"
  # --- SonarQube ---------------------------------------------------------------------------------
  # Mandatory. Vulnerabilities block. Security hotspots and other BLOCKER/CRITICAL/HIGH issues warn
  # and need triage (CLAUDE.md). The API analysis needs target/classes and the JaCoCo report, so run
  # ./mvnw verify first (doctor does this). Results are written to docs/ for review.
  # Project-pinned host. Do not read $SONAR_HOST_URL: it holds a bare IP without scheme or port.
  sonar_host="http://10.16.35.113:9000"
  if ! command -v sonar-scanner >/dev/null; then
    echo "ERROR: sonar-scanner CLI is not installed."
    exit 1
  fi
  if [ -z "${SONAR_TOKEN:-}" ]; then
    echo "ERROR: SONAR_TOKEN is not set."
    exit 1
  fi
  if ! curl -sf --max-time 5 "$sonar_host/api/system/status" >/dev/null; then
    echo "ERROR: SonarQube host $sonar_host is not reachable (internal network or VPN required)."
    exit 1
  fi
  if ! curl -sf --max-time 5 -u "$SONAR_TOKEN:" "$sonar_host/api/authentication/validate" | grep -q '"valid":true'; then
    echo "ERROR: SONAR_TOKEN is not valid for $sonar_host."
    exit 1
  fi
  if [ ! -d "$project_root/api/target/classes" ]; then
    echo "ERROR: api/target/classes is missing. Run (cd api && ./mvnw verify) first."
    exit 1
  fi

  sonar_issue_filter='
    def high_priority:
      (.severity == "BLOCKER" or .severity == "CRITICAL")
      or any(.impacts[]?; .severity == "BLOCKER" or .severity == "HIGH");
    def active:
      (.status // "OPEN") | IN("OPEN", "CONFIRMED", "REOPENED");
    ([.issues[]? | select(high_priority and active)
      | {key, rule, severity, impactSeverities: ([.impacts[]?.severity] | unique), type, component,
         line, message, effort, status}]) as $issues
    | {total: ($issues | length), issues: $issues}
  '
  sonar_failed=0
  mkdir -p "$project_root/docs"
  for module in api ui; do
    key="tech-demo-$module"
    (cd "$project_root/$module" && sonar-scanner -Dsonar.host.url="$sonar_host" -Dsonar.token="$SONAR_TOKEN")
    # The server processes the report asynchronously. Wait, so the gate reads this analysis.
    ce_task_id="$(sed -n 's/^ceTaskId=//p' "$project_root/$module/.scannerwork/report-task.txt")"
    ce_status=""
    for _ in $(seq 1 60); do
      ce_status="$(curl -sf -u "$SONAR_TOKEN:" "$sonar_host/api/ce/task?id=$ce_task_id" | jq -r '.task.status')"
      case "$ce_status" in SUCCESS | FAILED | CANCELED) break ;; esac
      sleep 5
    done
    if [ "$ce_status" != "SUCCESS" ]; then
      echo "ERROR: SonarQube processing of $key ended with status '${ce_status:-timeout}'."
      exit 1
    fi
    curl -sf -u "$SONAR_TOKEN:" "$sonar_host/api/issues/search?componentKeys=$key&ps=500&resolved=false" \
      | jq "$sonar_issue_filter" >"$project_root/docs/sonar-issues-$key.json"
    curl -sf -u "$SONAR_TOKEN:" "$sonar_host/api/measures/component?component=$key&metricKeys=bugs,vulnerabilities,security_hotspots,code_smells,coverage" \
      | jq '.' >"$project_root/docs/sonar-metrics-$key.json"
    metric() {
      jq -r --arg m "$1" '.component.measures[] | select(.metric == $m) | .value' \
        "$project_root/docs/sonar-metrics-$key.json"
    }
    vulnerabilities="$(metric vulnerabilities)"
    echo "$key: vulnerabilities=$vulnerabilities bugs=$(metric bugs) hotspots=$(metric security_hotspots)" \
      "high-priority issues=$(jq .total "$project_root/docs/sonar-issues-$key.json")"
    if [ "${vulnerabilities:-1}" != "0" ]; then
      echo "ERROR: SonarQube reports $vulnerabilities vulnerabilities in $key."
      sonar_failed=1
    fi
    if [ "$(metric security_hotspots)" != "0" ]; then
      echo "WARNING: $key has security hotspots to review: $sonar_host/security_hotspots?id=$key"
    fi
    if [ "$(jq .total "$project_root/docs/sonar-issues-$key.json")" != "0" ]; then
      echo "WARNING: $key has BLOCKER/CRITICAL/HIGH issues: docs/sonar-issues-$key.json"
    fi
  done
  if [ "$sonar_failed" -ne 0 ]; then
    exit 1
  fi
}

all_steps=(semgrep pins trivy npm-audit fossa sonar)
if [ "$#" -gt 0 ]; then
  steps=("$@")
else
  steps=("${all_steps[@]}")
fi

echo "### Security scan started: ${steps[*]}"
for step in "${steps[@]}"; do
  case "$step" in
    semgrep | pins | trivy | npm-audit | fossa | sonar) "step_${step//-/_}" ;;
    *)
      echo "ERROR: unknown step '$step'. Steps: ${all_steps[*]}"
      exit 2
      ;;
  esac
done
echo "### Security scan completed successfully"
