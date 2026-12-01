#!/bin/bash
set -euo pipefail

# Git doesn't keep track of the executable bit on files in the repo
# for security reasons - we need to restore them here

# --legacy-peer-deps is mandatory. The reason is in CLAUDE.md (lockfile constraints).
# The flag must match the CircleCI install, or npm ci reports the lockfile as out of sync.
npm ci --legacy-peer-deps

find node_modules/ -type d -name 'bin' -exec chmod -R +x {} \;
find node_modules/ -type d -name '.bin' -exec chmod -R +x {} \;

npm run lint && npm run build
