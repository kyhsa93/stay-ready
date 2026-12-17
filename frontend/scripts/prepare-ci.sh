#!/usr/bin/env bash
set -euo pipefail
for source in src/app/{page,layout,error}.tsx; do
  test -s "$source" || { echo "제품 진입점이 없습니다. $source" >&2; exit 1; }
done
