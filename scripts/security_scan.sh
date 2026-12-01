#!/usr/bin/env bash
set -euo pipefail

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

echo "### Security scan started"

if ! command -v semgrep >/dev/null; then
  echo "ERROR: semgrep is required"
  exit 1
fi

if ! command -v trivy >/dev/null; then
  echo "ERROR: trivy is required"
  exit 1
fi

semgrep scan \
  --metrics off \
  --no-trace \
  --config p/security-audit \
  --config p/secrets \
  --config p/owasp-top-ten \
  "$project_root"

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

trivy fs \
  --scanners vuln,secret,misconfig \
  --severity HIGH,CRITICAL \
  --exit-code 1 \
  "$project_root"

(
  cd "$project_root/ui"
  npm audit --audit-level=high
)

echo "### Security scan completed successfully"
