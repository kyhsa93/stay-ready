#!/usr/bin/env bash
set -euo pipefail
if [[ ! -e src/app && ! -e app && ! -e pages && ! -e src/pages ]]; then
  if [[ -d src ]] && [[ -n "$(find src -type f ! -path 'src/shared/api/generated/*' -print -quit)" ]]; then
    echo 'Frontend sources exist without an app. Refusing to mix fixtures with real code.' >&2
    exit 1
  fi
  echo "::notice::No frontend app. Testing CI fixtures only."
  mkdir -p src
  touch .ui-smoke
  cp -R ../tools/frontend-smoke/src/app src/
  if [[ ! -e e2e ]]; then cp -R ../tools/frontend-smoke/e2e .; fi
fi
