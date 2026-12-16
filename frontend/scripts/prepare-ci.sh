#!/usr/bin/env bash
set -euo pipefail
if [[ ! -e src/app && ! -e app && ! -e pages && ! -e src/pages ]]; then
  if [[ -f src/shared/api/index.ts ]] && ! cmp -s src/shared/api/index.ts <(echo 'export type * as StayReady from "./generated/stayready/openapi";'); then
    echo 'Only the contract type export is allowed before app setup.' >&2
    exit 1
  fi
  if [[ -d src ]] && [[ -n "$(find src -type f ! -path 'src/shared/api/generated/*' ! -path 'src/shared/api/index.ts' -print -quit)" ]]; then
    echo 'Frontend sources exist without an app. Refusing to mix fixtures with real code.' >&2
    exit 1
  fi
  echo "::notice::No frontend app. Testing CI fixtures only."
  mkdir -p src
  touch .ui-smoke
  cp -R ../tools/frontend-smoke/src/app src/
  if [[ ! -e e2e ]]; then cp -R ../tools/frontend-smoke/e2e .; fi
fi
