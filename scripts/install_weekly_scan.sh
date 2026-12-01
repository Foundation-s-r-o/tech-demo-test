#!/usr/bin/env bash
# Installs (or with --uninstall removes) the launchd agent that runs
# scripts/weekly_security_scan.sh every Monday at 09:00. launchd runs a missed job after wake.
# The plist is generated here because it needs this machine's absolute repo path.
#   Install:   scripts/install_weekly_scan.sh
#   Run now:   launchctl kickstart "gui/$(id -u)/com.foundation.tech-demo-security"
#   Logs:      ~/Library/Logs/tech-demo-security/
#   Uninstall: scripts/install_weekly_scan.sh --uninstall
set -euo pipefail

label="com.foundation.tech-demo-security"
plist="$HOME/Library/LaunchAgents/$label.plist"
domain="gui/$(id -u)"
project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
log_dir="$HOME/Library/Logs/tech-demo-security"

launchctl bootout "$domain/$label" 2>/dev/null || true
if [ "${1:-}" = "--uninstall" ]; then
  rm -f "$plist"
  echo "Removed $label."
  exit 0
fi

mkdir -p "$log_dir" "$(dirname "$plist")"
cat >"$plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>$label</string>
    <key>ProgramArguments</key>
    <array>
        <string>/bin/zsh</string>
        <string>-i</string>
        <string>-c</string>
        <string>$project_root/scripts/weekly_security_scan.sh</string>
    </array>
    <key>StartCalendarInterval</key>
    <dict>
        <key>Weekday</key>
        <integer>1</integer>
        <key>Hour</key>
        <integer>9</integer>
        <key>Minute</key>
        <integer>0</integer>
    </dict>
    <key>RunAtLoad</key>
    <false/>
    <key>StandardOutPath</key>
    <string>$log_dir/launchd.out.log</string>
    <key>StandardErrorPath</key>
    <string>$log_dir/launchd.err.log</string>
</dict>
</plist>
PLIST
plutil -lint "$plist" >/dev/null
launchctl bootstrap "$domain" "$plist"
echo "Installed $label (Mondays 09:00). Plist: $plist"
