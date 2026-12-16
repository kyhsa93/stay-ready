set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
python3 -m venv "$work/venv"
export PATH="$work/venv/bin:$PATH"
python -m pip install --disable-pip-version-check -q -r tests/e2e/requirements.txt
export PYTHONDONTWRITEBYTECODE=1
export E2E_START_COMMAND="python -B -m tools.e2e.stack"
export E2E_CONTROL_COMMAND="python -B -m tools.e2e.control"
(cd backend && ./gradlew --no-daemon clean bootJar)
python -B -m pytest -p no:cacheprovider tests/e2e -q "$@"
