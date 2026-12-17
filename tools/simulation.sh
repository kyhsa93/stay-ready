#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
project=${1-}
action=${2-}
case "$project" in
  sr-?*) ;;
  *) echo '전용 프로젝트 이름(sr-로 시작)을 지정하세요.' >&2; exit 2 ;;
esac
case "${SIM_MODE-}" in
  demo|random|chaos) ;;
  *) echo 'SIM_MODE에 demo, random, chaos 중 하나를 지정하세요.' >&2; exit 2 ;;
esac
if [ "$#" -lt 2 ]; then exit 2; fi
shift 2
case "$action" in
  up) set -- up --build --force-recreate --wait ;;
  down) set -- down ;;
  logs|exec|kill|ps) set -- "$action" "$@" ;;
  *) echo 'up, down, logs, exec, kill, ps 중 하나를 지정하세요.' >&2; exit 2 ;;
esac
exec docker compose -f compose.yaml -f tests/compose.simulation.yaml -p "$project" "$@"
