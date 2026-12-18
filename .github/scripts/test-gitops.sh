set -euo pipefail
root=$PWD
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.org
export GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.org
git init -q --bare -b main remote
git clone -q remote source
cd source
mkdir frontend backend
touch frontend/app backend/app
git add .
git commit -qm initial
first=$(git rev-parse HEAD)
echo a > frontend/app
git commit -qam frontend
second=$(git rev-parse HEAD)
echo b > backend/app
git commit -qam backend
third=$(git rev-parse HEAD)
git push -q origin main
git clone -q ../remote ../other
scripts="$root/.github/scripts"
changes() {
  bash "$scripts/changed.sh" "$1" "$2" "$3"
}
[[ $(changes frontend "$first" "$second") == changed=true ]]
[[ $(changes backend "$first" "$second") == changed=false ]]
[[ $(changes frontend "$second" "$third") == changed=false ]]
[[ $(changes backend "$second" "$third") == changed=true ]]
[[ $(changes frontend "$first" "$third") == changed=true ]]
[[ $(changes backend "" "$third") == changed=true ]]
bash "$scripts/gitops.sh" frontend "$second" &
pid=$!
(cd ../other && bash "$scripts/gitops.sh" backend "$third")
wait "$pid"
bash "$scripts/gitops.sh" frontend "$first"
bash "$scripts/gitops.sh" backend "$third"
git fetch -q origin gitops
git show FETCH_HEAD:frontend.yaml > frontend.yaml
git show FETCH_HEAD:backend.yaml > backend.yaml
chart="$root/deploy/stay-ready"
helm lint "$chart" -f frontend.yaml -f backend.yaml
helm template stay-ready "$chart" -f frontend.yaml -f backend.yaml > rendered
grep -F "stay-ready-frontend:$second" rendered
grep -F "stay-ready-backend:$third" rendered
if helm template stay-ready "$chart" -f frontend.yaml -f backend.yaml --set frontend.image.tag=latest >/dev/null 2>&1; then exit 1; fi
