#!/usr/bin/env bash
set -euo pipefail
npm run api:check
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work"/{frontend/scripts,contracts,.github/rest}
cp ../.github/rest/check.cjs "$work/.github/rest/"
cp ../tools/frontend-smoke/openapi.json "$work/contracts/"
cp scripts/contracts.mjs "$work/frontend/scripts/"
cp package.json "$work/frontend/"
ln -s "$PWD/node_modules" "$work/frontend/node_modules"
cd "$work/frontend"
npm run api:generate
if grep -Fq "@description Ready" src/shared/api/generated/openapi.ts; then exit 1; fi
grep -Fq "200:" src/shared/api/generated/openapi.ts
npm run api:check
echo '// drift' >> src/shared/api/generated/openapi.ts
if npm run api:check > "$work/drift.log" 2>&1; then exit 1; fi
grep -q 'API types out of date' "$work/drift.log"
echo 'API drift detected in isolated fixture'
