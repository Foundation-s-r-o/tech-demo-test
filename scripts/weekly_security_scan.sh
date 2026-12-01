#!/usr/bin/env bash
# Weekly full security scan (stage S4 in CLAUDE.md "Verifying Code Changes").
# Builds the API (SonarQube needs classes and the JaCoCo report), then runs every step of
# security_scan.sh, including FOSSA and SonarQube. Writes a daily log and shows a macOS notification.
# Started by launchd (scripts/install_weekly_scan.sh) through an interactive zsh, which loads
# SONAR_TOKEN and FOSSA_API_KEY from ~/.zshrc.
# No nounset: SDKMAN functions read unset variables.
set -o pipefail

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# launchd starts with a minimal PATH. Add the usual locations of uvx, trivy, fossa and sonar-scanner.
export PATH="$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"
log_dir="$HOME/Library/Logs/tech-demo-security"
log_file="$log_dir/$(date +%Y-%m-%d).log"
mkdir -p "$log_dir"

notify() {
  osascript -e "display notification \"$1\" with title \"tech-demo security scan\"" >/dev/null 2>&1 || true
}

run_scan() {
  echo "=== Weekly security scan started $(date '+%Y-%m-%d %H:%M:%S') ==="
  cd "$project_root" || return 1
  git fetch --quiet origin && echo "HEAD $(git rev-parse --short HEAD), origin/main $(git rev-parse --short origin/main)"
  # shellcheck disable=SC1091
  source "$HOME/.sdkman/bin/sdkman-init.sh" || return 1
  (cd api && sdk env >/dev/null && ./mvnw -q clean verify) || return 1
  ./scripts/security_scan.sh
}

if run_scan >>"$log_file" 2>&1; then
  echo "=== Done: passed $(date '+%H:%M:%S') ===" >>"$log_file"
  notify "Passed. Log: $log_file"
  exit 0
fi
echo "=== Done: FAILED $(date '+%H:%M:%S') ===" >>"$log_file"
notify "FAILED. Log: $log_file"
exit 1
