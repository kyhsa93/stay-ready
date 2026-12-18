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
mkdir frontend backend deploy
cp -R "$root/deploy/stay-ready" deploy/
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
echo >> deploy/stay-ready/values.yaml
git commit -qam chart
fourth=$(git rev-parse HEAD)
git push -q origin main
git clone -q ../remote ../other
scripts="$root/.github/scripts"
changes() {
  bash "$scripts/changed.sh" "$1" "$2" "$3"
}
[[ $(changes chart "$third" "$fourth") == changed=true ]]
[[ $(changes chart "$first" "$third") == changed=false ]]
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
bash "$scripts/gitops.sh" chart "$fourth"
bash "$scripts/gitops.sh" chart "$first"
bash "$scripts/gitops.sh" backend "$fourth"
git fetch -q origin gitops
[[ $(git rev-parse FETCH_HEAD:chart) == $(git rev-parse "$fourth:deploy/stay-ready") ]]
mkdir "$work/render"
git archive FETCH_HEAD | tar -x -C "$work/render"
cd "$work/render"
ruby -ryaml -e '
  spec = YAML.load_file(ARGV[0]).fetch("spec")
  source = spec.fetch("source")
  abort if spec.key?("sources") || source["targetRevision"] != "gitops"
  Dir.chdir(source.fetch("path")) do
    flags = source.fetch("helm").fetch("valueFiles").flat_map { |file| ["-f", file] }
    system("helm", "lint", ".", *flags, exception: true)
    system("helm", "template", "stay-ready", ".", *flags, out: "rendered", exception: true)
    abort if system("helm", "template", "stay-ready", ".", *flags, "--set", "frontend.image.tag=latest", out: File::NULL, err: File::NULL)
  end
' "$root/deploy/application.yaml"
grep -F "stay-ready-frontend:$second" chart/rendered
grep -F "stay-ready-backend:$fourth" chart/rendered
