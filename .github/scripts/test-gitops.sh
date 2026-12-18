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
cp -R "$root/deploy" deploy
sed -E 's/^    tag: "[0-9a-f]{40}"$/    tag: ""/' deploy/values.yaml > "$work/values"
cp "$work/values" deploy/values.yaml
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
echo >> deploy/values.yaml
git commit -qam chart
fourth=$(git rev-parse HEAD)
git push -q origin main
git clone -q ../remote ../other
scripts="$root/.github/scripts"
changes() {
  bash "$scripts/changed.sh" "$1" "$2" "$3"
}
[[ $(changes frontend "$third" "$fourth") == changed=false ]] || exit 1
[[ $(changes backend "$third" "$fourth") == changed=false ]] || exit 1
[[ $(changes frontend "$first" "$second") == changed=true ]] || exit 1
[[ $(changes backend "$first" "$second") == changed=false ]] || exit 1
[[ $(changes frontend "$second" "$third") == changed=false ]] || exit 1
[[ $(changes backend "$second" "$third") == changed=true ]] || exit 1
[[ $(changes frontend "$first" "$third") == changed=true ]] || exit 1
[[ $(changes backend "" "$third") == changed=true ]] || exit 1
bash "$scripts/gitops.sh" frontend "$second" &
pid=$!
(cd ../other && bash "$scripts/gitops.sh" backend "$third")
wait "$pid"
git fetch -q origin main
both=$(git rev-parse FETCH_HEAD)
[[ $(git rev-list --count "$fourth..$both") == 2 ]] || exit 1
[[ $(git diff --name-only "$fourth" "$both") == deploy/values.yaml ]] || exit 1
[[ $(changes frontend "$fourth" "$both") == changed=false ]] || exit 1
[[ $(changes backend "$fourth" "$both") == changed=false ]] || exit 1
bash "$scripts/gitops.sh" frontend "$first"
bash "$scripts/gitops.sh" backend "$third"
if bash "$scripts/gitops.sh" chart "$fourth"; then exit 1; fi
if bash "$scripts/gitops.sh" backend latest; then exit 1; fi
git fetch -q origin main
[[ $(git rev-parse FETCH_HEAD) == "$both" ]] || exit 1
bash "$scripts/gitops.sh" backend "$fourth"
bash "$scripts/gitops.sh" backend "$third"
git fetch -q origin main
[[ $(git rev-parse FETCH_HEAD^) == "$both" ]] || exit 1
git show "$fourth:deploy/values.yaml" > "$work/before"
git show FETCH_HEAD:deploy/values.yaml > "$work/after"
ruby -ryaml - "$work/before" "$work/after" "$second" "$fourth" <<'RUBY'
before, after, frontend, backend = ARGV
values = YAML.safe_load(File.read(before))
values["frontend"]["image"]["tag"] = frontend
values["backend"]["image"]["tag"] = backend
abort unless YAML.safe_load(File.read(after)) == values
RUBY
mkdir "$work/render"
git archive FETCH_HEAD | tar -x -C "$work/render"
cd "$work/render/deploy"
helm lint .
helm template stay-ready . > "$work/rendered"
if helm template stay-ready . --set frontend.image.tag=latest >/dev/null 2>&1; then
  exit 1
fi
grep -F "stay-ready-frontend:$second" "$work/rendered"
grep -F "stay-ready-backend:$fourth" "$work/rendered"
