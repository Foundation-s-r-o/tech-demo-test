#!/usr/bin/env bash
# Fails when ui/src/api/generated differs from a fresh client generated from ui/api-docs.json.
# Used by doctor and by the CircleCI e2e-playwright job. Needs Node and a JRE (the generator).
set -euo pipefail

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp_gen="$(mktemp -d)"
trap 'rm -rf "$tmp_gen"' EXIT

cd "$project_root/ui"
npx openapi-generator-cli generate -i api-docs.json -g typescript-axios -o "$tmp_gen" \
  --additional-properties=useSingleRequestParameter=true,stringEnums=true,supportsES6=true \
  --global-property=apiDocs=false,modelDocs=false >/dev/null
# .openapi-generator/ is bookkeeping metadata. Its file list differs between a fresh directory
# and in-place generation. Only the emitted client code matters.
if ! diff -r --exclude=.openapi-generator "$tmp_gen" src/api/generated; then
  echo "ERROR: src/api/generated is out of sync with api-docs.json."
  echo "       Run 'npm run generate-openapi-services' and commit the result."
  exit 1
fi
echo "OpenAPI client is in sync with api-docs.json."
